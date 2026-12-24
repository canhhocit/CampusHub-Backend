package com.campushub.modules.wallet.service;

import java.math.BigDecimal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class FinanceReport {
    private final JdbcTemplate jdbc;

    public FinanceReport(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Summary(BigDecimal availableBalances, BigDecimal frozenBalances,
                          BigDecimal heldPrices, BigDecimal heldDeposits, BigDecimal disputedFunds,
                          BigDecimal earnedFees, BigDecimal totalLiabilities, long reviewOrders) {}

    // One statement gives wallet balances and order allocations the same DB snapshot.
    // Aggregate by order first: joining individual credits would multiply prices and fees.
    private static final String SUMMARY = """
            WITH credits AS (
                SELECT order_id,
                    COUNT(CASE WHEN type = 'ORDER_PAYOUT' THEN 1 END) AS payouts,
                    SUM(CASE WHEN type = 'ORDER_PAYOUT' THEN amount ELSE 0 END) AS paid_out,
                    COUNT(CASE WHEN type = 'DEPOSIT_REFUND' THEN 1 END) AS deposits,
                    SUM(CASE WHEN type = 'DEPOSIT_REFUND' THEN amount ELSE 0 END) AS returned_deposit,
                    COUNT(CASE WHEN type = 'ORDER_REFUND' THEN 1 END) AS refunds
                FROM wallet_transactions
                WHERE order_id IS NOT NULL
                GROUP BY order_id
            ), allocation AS (
                SELECT o.status, o.inspection_deadline, o.platform_fee,
                    CASE WHEN COALESCE(c.payouts, 0) = 0 THEN o.price_snapshot ELSE 0 END AS held_price,
                    CASE WHEN COALESCE(c.deposits, 0) = 0 THEN o.deposit_amount - o.compensation ELSE 0 END AS held_deposit,
                    CASE WHEN c.payouts = 1 AND c.paid_out = o.seller_payout + o.compensation
                            AND c.paid_out + o.platform_fee = o.price_snapshot + o.compensation
                            AND o.platform_fee >= 0 AND o.status = 'COMPLETED'
                         THEN 1 ELSE 0 END AS settled,
                    CASE WHEN c.payouts > 0 THEN 1 ELSE 0 END AS has_payout,
                    CASE WHEN c.deposits > 1 OR (c.deposits = 1 AND c.returned_deposit <> o.deposit_amount - o.compensation)
                            OR COALESCE(c.refunds, 0) > 0
                            OR o.price_snapshot <> o.seller_payout + o.platform_fee
                         THEN 1 ELSE 0 END AS inconsistent,
                    CASE WHEN EXISTS (SELECT 1 FROM order_disputes d WHERE d.order_id = o.id AND d.status = 'OPEN')
                         THEN 1 ELSE 0 END AS disputed
                FROM orders o LEFT JOIN credits c ON c.order_id = o.id
                WHERE o.payment_status = 'PAID'
            )
            SELECT (SELECT COALESCE(SUM(balance), 0) FROM wallets) AS available,
                   (SELECT COALESCE(SUM(frozen_balance), 0) FROM wallets) AS frozen,
                   COALESCE(SUM(held_price), 0) AS prices,
                   COALESCE(SUM(held_deposit), 0) AS deposits,
                   COALESCE(SUM(CASE WHEN disputed = 1 THEN held_price + held_deposit ELSE 0 END), 0) AS disputed_total,
                   COALESCE(SUM(CASE WHEN settled = 1 AND inconsistent = 0 THEN platform_fee ELSE 0 END), 0) AS fees,
                   COUNT(CASE WHEN inconsistent = 1 OR settled <> has_payout
                              OR (status = 'COMPLETED' AND inspection_deadline IS NULL AND disputed = 0 AND held_price > 0)
                              OR (settled = 1 AND held_deposit > 0) THEN 1 END) AS review_count
            FROM allocation
            """;

    public Summary summary() {
        return jdbc.queryForObject(SUMMARY, (rs, row) -> {
            BigDecimal available = rs.getBigDecimal("available");
            BigDecimal frozen = rs.getBigDecimal("frozen");
            BigDecimal prices = rs.getBigDecimal("prices");
            BigDecimal deposits = rs.getBigDecimal("deposits");
            return new Summary(available, frozen, prices, deposits, rs.getBigDecimal("disputed_total"),
                    rs.getBigDecimal("fees"), available.add(frozen).add(prices).add(deposits),
                    rs.getLong("review_count"));
        });
    }
}
