package com.campushub.modules.wallet.service;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Service
public class TreasuryService {
    private final JdbcTemplate db;
    private final FinanceReport report;
    private final String destination;
    private final List<String> creators, reviewers, accountants;

    public TreasuryService(JdbcTemplate db, FinanceReport report,
            @Value("${app.finance.destination:}") String destination,
            @Value("${app.finance.requesters:}") List<String> creators,
            @Value("${app.finance.approvers:}") List<String> reviewers,
            @Value("${app.finance.reconcilers:}") List<String> accountants) {
        this.db = db;
        this.report = report;
        this.destination = destination.trim();
        this.creators = creators;
        this.reviewers = reviewers;
        this.accountants = accountants;
    }

    public record Command(String action, String ticket, BigDecimal amount, String reason, String reference) {}
    public record Event(long id, String ticket, String kind, String state, BigDecimal amount, String destination,
                        String actor, String originator, String reason, String reference, Instant at) {}
    public record Limits(BigDecimal cash, BigDecimal earned, BigDecimal reserved, BigDecimal available,
                         BigDecimal expected, String block, String destination, boolean canCreate,
                         boolean canReview, boolean canReconcile, List<Event> recent) {}

    private static final org.springframework.jdbc.core.RowMapper<Event> EVENT = (rs, i) ->
            new Event(rs.getLong("id"), rs.getString("ticket"), rs.getString("kind"),
                    rs.getString("state"), rs.getBigDecimal("amount"), rs.getString("destination"),
                    rs.getString("actor"), rs.getString("originator"), rs.getString("reason"),
                    rs.getString("external_ref"), rs.getTimestamp("recorded_at").toInstant());

    public List<Map<String, Object>> entries(int page, Long order) {
        return db.queryForList("""
                SELECT source_key, order_id, debit, credit, amount, recorded_at
                FROM finance_entries WHERE (cast(? as bigint) IS NULL OR order_id = ?)
                ORDER BY recorded_at DESC, source_key LIMIT 50 OFFSET ?
                """, order, order, Math.max(0L, page * 50L));
    }

    public List<Event> audit(String ticket) {
        return db.query("select * from treasury_events where ticket=? order by id", EVENT, ticket);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Limits limits(String actor) {
        var s = report.summary();
        var balances = db.queryForMap("""
                SELECT COALESCE(SUM(CASE WHEN state='PAID' THEN amount ELSE 0 END),0) spent,
                       COALESCE(SUM(CASE WHEN state IN ('PENDING','PROCESSING','UNKNOWN') THEN amount ELSE 0 END),0) reserved,
                       COUNT(CASE WHEN state='UNKNOWN' THEN 1 END) uncertain
                  FROM treasury_latest WHERE kind='WITHDRAWAL'
                """);
        BigDecimal earned = s.earnedFees().subtract((BigDecimal)balances.get("spent"));
        BigDecimal reserved = (BigDecimal)balances.get("reserved");
        BigDecimal expected = s.totalLiabilities().add(earned);
        var statements = db.query("SELECT * FROM treasury_latest WHERE kind='STATEMENT' ORDER BY id DESC LIMIT 1", EVENT);
        Event statement = statements.isEmpty() ? null : statements.get(0);
        BigDecimal cash = statement == null ? null : statement.amount();
        String block = null;
        var ledger = db.queryForMap("""
                SELECT COALESCE(SUM(CASE WHEN debit='CASH' THEN amount WHEN credit='CASH' THEN -amount ELSE 0 END),0) cash,
                       COALESCE(SUM(CASE WHEN credit='REVENUE' THEN amount WHEN debit='REVENUE' THEN -amount ELSE 0 END),0) revenue,
                       COALESCE(SUM(CASE WHEN credit='PRICE' THEN amount WHEN debit='PRICE' THEN -amount ELSE 0 END),0) price,
                       COALESCE(SUM(CASE WHEN credit='DEPOSIT' THEN amount WHEN debit='DEPOSIT' THEN -amount ELSE 0 END),0) deposit,
                       COALESCE(SUM(CASE WHEN credit='USER_WALLET' THEN amount WHEN debit='USER_WALLET' THEN -amount ELSE 0 END),0) wallets,
                       COALESCE(SUM(CASE WHEN credit='FROZEN' THEN amount WHEN debit='FROZEN' THEN -amount ELSE 0 END),0) frozen
                FROM finance_entries
                """);
        if (destination.isBlank()) block = "Chưa cấu hình tài khoản nhận của tổ chức";
        else if (s.reviewOrders() > 0 || expected.compareTo((BigDecimal)ledger.get("cash")) != 0
                || earned.compareTo((BigDecimal)ledger.get("revenue")) != 0
                || s.heldPrices().compareTo((BigDecimal)ledger.get("price")) != 0
                || s.heldDeposits().compareTo((BigDecimal)ledger.get("deposit")) != 0
                || s.availableBalances().compareTo((BigDecimal)ledger.get("wallets")) != 0
                || s.frozenBalances().compareTo((BigDecimal)ledger.get("frozen")) != 0)
            block = "Sổ cái chưa khớp với giao dịch hoặc ví";
        else if (((Number)balances.get("uncertain")).longValue() > 0) block = "Có lệnh chưa rõ kết quả";
        else if (statement == null || !"CONFIRMED".equals(statement.state())
                || statement.at().isBefore(Instant.now().minusSeconds(86400)))
            block = "Cần sao kê được duyệt trong 24 giờ qua";
        else if (expected.compareTo(cash) != 0 || cash.compareTo(s.totalLiabilities()) < 0)
            block = "Số dư thực tế và sổ cái chưa khớp";
        var available = block == null ? cash.subtract(s.totalLiabilities()).min(earned).subtract(reserved).max(BigDecimal.ZERO)
                : BigDecimal.ZERO;
        return new Limits(cash, earned, reserved, available, expected, block, destination, creators.contains(actor),
                reviewers.contains(actor), accountants.contains(actor),
                db.query("SELECT * FROM treasury_latest ORDER BY CASE WHEN state IN ('PENDING','UNKNOWN','PROCESSING') THEN 0 ELSE 1 END, id DESC LIMIT 100", EVENT));
    }

    private void check(boolean ok) {
        if (!ok) throw new AppException(ErrorCode.TREASURY_CONFLICT);
    }

    private void permit(boolean ok) {
        if (!ok) throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
    }

    // A human authorizes a single external transfer. Timeouts keep the reservation until verified.
    @Transactional
    public Event submit(Command c, String key, String actor) {
        check(key != null && key.length() <= 100 && !key.isBlank() && c.action() != null
                && c.reason() != null && !c.reason().isBlank() && c.reason().length() <= 500);
        db.queryForObject("SELECT id FROM treasury_lock WHERE id=1 FOR UPDATE", Integer.class);
        String fingerprint;
        try {
            fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(List.of(actor, c))));
        } catch (Exception e) { throw new IllegalStateException(e); }
        var prior = db.queryForList("SELECT fingerprint FROM treasury_events WHERE request_key=?", String.class, key);
        if (!prior.isEmpty()) {
            check(prior.get(0).equals(fingerprint));
            return db.queryForObject("SELECT * FROM treasury_events WHERE request_key=?", EVENT, key);
        }
        String ticket = UUID.randomUUID().toString();
        String kind = c.action();
        String creator = actor;
        String state = "PENDING";
        String target = destination;
        BigDecimal amount = c.amount();
        String ref = null;
        if (kind.equals("STATEMENT") || kind.equals("WITHDRAWAL")) {
            check(amount != null && amount.signum() >= 0 && amount.stripTrailingZeros().scale() <= 0
                    && amount.compareTo(new BigDecimal("1e18")) < 0);
            if (kind.equals("STATEMENT")) {
                permit(accountants.contains(actor));
                target = "";
                ref = reference(c);
                check(db.queryForObject("SELECT count(*) FROM treasury_latest WHERE kind='STATEMENT' AND state='PENDING'", Long.class) == 0);
            } else {
                permit(creators.contains(actor));
                check(amount.signum() > 0 && amount.compareTo(limits(actor).available()) <= 0);
            }
        } else {
            var rows = db.query("SELECT * FROM treasury_latest WHERE ticket=?", EVENT, c.ticket());
            check(rows.size() == 1);
            Event old = rows.get(0);
            ticket = old.ticket();
            kind = old.kind();
            creator = old.originator();
            amount = old.amount();
            target = old.destination();
            boolean pending = old.state().equals("PENDING");
            boolean statement = kind.equals("STATEMENT");
            if (c.action().equals("CANCEL")) {
                permit(actor.equals(creator));
                check(pending);
                state = "CANCELLED";
            } else if (c.action().equals("APPROVE") || c.action().equals("REJECT")) {
                permit(reviewers.contains(actor) && !actor.equals(creator));
                check(pending);
                if (c.action().equals("REJECT")) state = "REJECTED";
                else if (statement) {
                    check(old.at().isAfter(Instant.now().minusSeconds(86400)));
                    state = "CONFIRMED";
                } else {
                    Limits limit = limits(actor);
                    check(target.equals(destination) && limit.block() == null && limit.earned().compareTo(limit.reserved()) >= 0);
                    state = "PROCESSING";
                }
            } else {
                permit(accountants.contains(actor) && !actor.equals(creator));
                check(!statement && (old.state().equals("PROCESSING") || old.state().equals("UNKNOWN")));
                state = c.action();
                if (state.equals("UNKNOWN")) check(old.state().equals("PROCESSING"));
                else {
                    check(state.equals("PAID") || state.equals("FAILED"));
                    ref = reference(c);
                }
            }
        }
        if (ref != null) check(db.queryForObject("SELECT count(*) FROM treasury_events WHERE external_ref=?", Long.class, ref) == 0);
        db.update("""
                INSERT INTO treasury_events(ticket,kind,state,amount,destination,actor,originator,reason,external_ref,request_key,fingerprint)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """, ticket, kind, state, amount, target, actor, creator, c.reason(), ref, key, fingerprint);
        return db.queryForObject("SELECT * FROM treasury_events WHERE request_key=?", EVENT, key);
    }

    private String reference(Command c) {
        check(c.reference() != null && c.reference().trim().matches("[A-Za-z0-9._/-]{3,100}"));
        return c.reference().trim().toUpperCase(Locale.ROOT);
    }
}
