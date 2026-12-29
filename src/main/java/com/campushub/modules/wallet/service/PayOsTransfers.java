package com.campushub.modules.wallet.service;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.wallet.entity.PayoutRequest;
import com.campushub.modules.wallet.enums.PayoutStatus;
import com.campushub.modules.wallet.repository.PayoutRequestRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.payos.PayOS;
import vn.payos.model.v1.payouts.*;
import vn.payos.service.blocking.v1.payouts.PayoutsService;

import java.time.LocalDateTime;
import java.util.Map;

@Service
@ConditionalOnProperty(name = "PAYOS_PAYOUT_ENABLED", havingValue = "true")
public class PayOsTransfers {
    private static final Logger log = LoggerFactory.getLogger(PayOsTransfers.class);
    private static final Map<String, String> BINS = Map.of(
            "VCB", "970436", "MB", "970422", "TCB", "970407", "ACB", "970416",
            "VPB", "970432", "TPB", "970423", "BIDV", "970418", "CTG", "970415",
            "STB", "970403", "VIB", "970441");

    private final PayoutRequestRepository requests;
    private final PayoutAdminService admin;
    private final TransactionTemplate transaction;
    private final PayoutsService api;

    @org.springframework.beans.factory.annotation.Autowired
    public PayOsTransfers(PayoutRequestRepository requests, PayoutAdminService admin,
                          TransactionTemplate transaction,
                          @Value("${PAYOS_PAYOUT_CLIENT_ID}") String client,
                          @Value("${PAYOS_PAYOUT_API_KEY}") String key,
                          @Value("${PAYOS_PAYOUT_CHECKSUM_KEY}") String checksum,
                          @Value("${app.payos.simulation-enabled:true}") boolean simulation) {
        this(requests, admin, transaction, createApi(client, key, checksum, simulation));
    }

    private static PayoutsService createApi(String client, String key, String checksum, boolean simulation) {
        if (simulation || client.isBlank() || key.isBlank() || checksum.isBlank()) {
            throw new IllegalStateException("Disable simulation and configure payout credentials before enabling transfers");
        }
        return new PayOS(client.trim(), key.trim(), checksum.trim()).payouts();
    }

    public PayOsTransfers(PayoutRequestRepository requests, PayoutAdminService admin,
                          TransactionTemplate transaction, PayoutsService api) {
        this.api = api;
        this.requests = requests;
        this.admin = admin;
        this.transaction = transaction;
    }

    static void validate(PayoutRequest p) {
        if (!BINS.containsKey(p.getBankCode()) || !p.getAccountNumber().matches("[0-9]{4,30}")
                || p.getAmount().signum() <= 0 || p.getAmount().stripTrailingZeros().scale() > 0) {
            throw new AppException(ErrorCode.INVALID_PAYOUT, "Kiểm tra ngân hàng, số tài khoản và số tiền nguyên VND");
        }
    }

    private record Claim(PayoutRequest payout, boolean firstAttempt) {}

    @Scheduled(fixedDelay = 30000)
    public void reconcile() {
        for (Long id : requests.findForReconciliation(PayoutStatus.PROCESSING, PageRequest.of(0, 20))) {
            try {
                // Commit the claim before doing network I/O. Only the first worker can submit.
                Claim claim = transaction.execute(status -> {
                    PayoutRequest p = requests.findByIdWithLock(id).orElseThrow();
                    LocalDateTime now = LocalDateTime.now();
                    if (p.getStatus() != PayoutStatus.PROCESSING ||
                            (p.getPayosCheckedAt() != null && p.getPayosCheckedAt().isAfter(now.minusSeconds(25)))) {
                        return null;
                    }
                    validate(p);
                    boolean first = p.getPayosCheckedAt() == null;
                    p.setPayosCheckedAt(now);
                    return new Claim(p, first);
                });
                if (claim == null) continue;
                PayoutRequest p = claim.payout();
                String ref = p.getReferenceCode();
                Payout result = transfer(api, p, claim.firstAttempt());
                if (result == null) {
                    log.warn("No unique PayOS match for payout #{}; verify before taking action", id);
                    continue;
                }
                var tx = result.getTransactions().get(0);
                if (tx.getState() == null) continue;
                switch (tx.getState()) {
                    case SUCCEEDED -> admin.settle(id, ref, true);
                    case FAILED, REVERSED, CANCELLED -> admin.settle(id, ref, false);
                    default -> { /* Still pending at PayOS. */ }
                }
            } catch (RuntimeException ex) {
                log.warn("Payout #{} awaiting reconciliation ({})", id, ex.getClass().getSimpleName());
            }
        }
    }

    static Payout transfer(PayoutsService api, PayoutRequest p, boolean first) {
        String ref = p.getReferenceCode();
        String bin = BINS.get(p.getBankCode());
        long amount = p.getAmount().longValueExact();
        Payout result;
        if (first) {
            result = api.create(PayoutRequests.builder().referenceId(ref).amount(amount)
                    .toBin(bin).toAccountNumber(p.getAccountNumber())
                    .description("CampusHub " + p.getId()).build(), ref);
        } else {
            var items = api.list(GetPayoutListParams.builder().referenceId(ref).build()).getItems();
            if (items.size() != 1 || !ref.equals(items.get(0).getReferenceId())) return null;
            result = api.get(items.get(0).getId());
        }
        if (result == null || !ref.equals(result.getReferenceId()) || result.getTransactions() == null
                || result.getTransactions().size() != 1) return null;
        var tx = result.getTransactions().get(0);
        if (!ref.equals(tx.getReferenceId()) || !bin.equals(tx.getToBin()) || !p.getAccountNumber().equals(tx.getToAccountNumber())
                || !Long.valueOf(amount).equals(tx.getAmount())) return null;
        return result;
    }
}
