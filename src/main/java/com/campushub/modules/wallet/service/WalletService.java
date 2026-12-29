package com.campushub.modules.wallet.service;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.dispute.enums.DisputeStatus;
import com.campushub.modules.dispute.repository.OrderDisputeRepository;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.entity.PaymentStatus;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.campushub.modules.wallet.dto.*;
import com.campushub.modules.wallet.entity.PayoutRequest;
import com.campushub.modules.wallet.entity.UserBankAccount;
import com.campushub.modules.wallet.entity.Wallet;
import com.campushub.modules.wallet.entity.WalletTransaction;
import com.campushub.modules.wallet.enums.PayoutStatus;
import com.campushub.modules.wallet.enums.TransactionType;
import com.campushub.modules.wallet.repository.PayoutRequestRepository;
import com.campushub.modules.wallet.repository.UserBankAccountRepository;
import com.campushub.modules.wallet.repository.WalletRepository;
import com.campushub.modules.wallet.repository.WalletTransactionRepository;
import com.campushub.modules.admin.service.SystemSettingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class WalletService {

    private static final Logger log = LoggerFactory.getLogger(WalletService.class);
    private static final BigDecimal MIN_WITHDRAWAL = new BigDecimal("10000.00");

    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;
    private final UserBankAccountRepository userBankAccountRepository;
    private final PayoutRequestRepository payoutRequestRepository;
    private final UserRepository userRepository;
    private final SystemSettingService systemSettingService;
    private final OrderRepository orderRepository;
    private final OrderDisputeRepository disputeRepository;
    private final com.campushub.infrastructure.idempotency.IdempotencyService idempotencyService;

    public WalletService(
            WalletRepository walletRepository,
            WalletTransactionRepository walletTransactionRepository,
            UserBankAccountRepository userBankAccountRepository,
            PayoutRequestRepository payoutRequestRepository,
            UserRepository userRepository,
            SystemSettingService systemSettingService,
            OrderRepository orderRepository,
            OrderDisputeRepository disputeRepository,
            com.campushub.infrastructure.idempotency.IdempotencyService idempotencyService
    ) {
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
        this.userBankAccountRepository = userBankAccountRepository;
        this.payoutRequestRepository = payoutRequestRepository;
        this.userRepository = userRepository;
        this.systemSettingService = systemSettingService;
        this.orderRepository = orderRepository;
        this.disputeRepository = disputeRepository;
        this.idempotencyService = idempotencyService;
    }

    @Transactional(readOnly = true)
    public WalletConfigResponse getWalletConfig() {
        return new WalletConfigResponse(systemSettingService.getMinWithdrawalAmount());
    }

    @Transactional
    public Wallet getOrCreateWallet(Long userId) {
        return walletRepository.findByUserId(userId).orElseGet(() -> {
            User user = userRepository.findById(userId)
                    .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
            Wallet w = new Wallet(user);
            return walletRepository.save(w);
        });
    }

    @Transactional(readOnly = true)
    public WalletResponse getWallet(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        Wallet wallet = walletRepository.findByUserId(user.getId())
                .orElseGet(() -> new Wallet(user));
        return new WalletResponse(user.getId(), user.getUsername(), wallet.getBalance(), wallet.getFrozenBalance());
    }

    @Transactional
    public void creditOrderPayout(Order order) {
        if (order == null || order.getId() == null) {
            return;
        }

        order = orderRepository.findByIdWithLock(order.getId())
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        if (order.awaitingInspection() || order.getStatus() != OrderStatus.COMPLETED
                || disputeRepository.existsByOrderIdAndStatus(order.getId(), DisputeStatus.OPEN)
                || walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_REFUND)) {
            return;
        }

        if (order.getPaymentStatus() != PaymentStatus.PAID) {
            log.warn("Order #{} is not PAID (status: {}), skipping payout credit", order.getId(), order.getPaymentStatus());
            return;
        }

        BigDecimal payout = order.getSellerPayout();
        if (payout != null) payout = payout.add(order.compensation);
        // A capped rental fee can consume the entire price. Record a zero payout
        // as the settlement marker so retries and later refunds see the same outcome.
        if (payout == null || payout.signum() < 0 || (payout.signum() == 0
                && (order.getPlatformFee() == null || order.getPlatformFee().signum() <= 0
                    || order.getPlatformFee().compareTo(order.getPriceSnapshot()) != 0))) {
            log.info("Order #{} has no seller payout to credit", order.getId());
            return;
        }

        if (walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_PAYOUT)) {
            log.warn("Order payout already credited for order #{}", order.getId());
            return;
        }

        Long sellerId = order.getSeller().getId();
        getOrCreateWallet(sellerId);
        Wallet wallet = walletRepository.findByUserIdWithLock(sellerId)
                .orElseThrow(() -> new AppException(ErrorCode.WALLET_NOT_FOUND));

        BigDecimal before = wallet.getBalance();
        BigDecimal after = before.add(payout);
        wallet.setBalance(after);
        walletRepository.save(wallet);

        WalletTransaction tx = new WalletTransaction();
        tx.setWallet(wallet);
        tx.setOrderId(order.getId());
        tx.setType(TransactionType.ORDER_PAYOUT);
        tx.setAmount(payout);
        tx.setBalanceBefore(before);
        tx.setBalanceAfter(after);
        BigDecimal priceSnapshot = order.getPriceSnapshot();
        BigDecimal platformFee = order.getPlatformFee();
        String description = "Doanh thu đơn hàng " + order.getOrderNumber();
        if (priceSnapshot != null && platformFee != null && platformFee.compareTo(BigDecimal.ZERO) > 0) {
            description += String.format(" (giá trị %,.0fđ − phí sàn %,.0fđ)",
                    priceSnapshot, platformFee).replace(',', '.');
        }
        if (order.compensation.signum() > 0) {
            description = "Tiền thuê sau phí " + order.getSellerPayout() + " + bồi thường " + order.compensation
                    + " đ • " + order.getOrderNumber();
        }
        tx.setDescription(description);
        walletTransactionRepository.save(tx);

        log.info("Credited seller payout {} VND for order #{} to user #{} (new balance: {})",
                payout, order.getId(), sellerId, after);
    }

    @Transactional
    public void refundRentalDeposit(Order order) {
        if (order == null || order.getId() == null) {
            return;
        }

        order = orderRepository.findByIdWithLock(order.getId())
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        if (order.awaitingInspection() || order.getStatus() != OrderStatus.COMPLETED
                || disputeRepository.existsByOrderIdAndStatus(order.getId(), DisputeStatus.OPEN)
                || walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_REFUND)) {
            return;
        }

        if (order.getPaymentStatus() != PaymentStatus.PAID) {
            log.warn("Order #{} is not PAID (status: {}), skipping deposit refund", order.getId(), order.getPaymentStatus());
            return;
        }

        BigDecimal deposit = order.getDepositAmount().subtract(order.compensation);
        if (deposit == null || deposit.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }

        if (walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.DEPOSIT_REFUND)) {
            log.warn("Rental deposit refund already credited for order #{}", order.getId());
            return;
        }

        Long buyerId = order.getBuyer().getId();
        getOrCreateWallet(buyerId);
        Wallet wallet = walletRepository.findByUserIdWithLock(buyerId)
                .orElseThrow(() -> new AppException(ErrorCode.WALLET_NOT_FOUND));

        BigDecimal before = wallet.getBalance();
        BigDecimal after = before.add(deposit);
        wallet.setBalance(after);
        walletRepository.save(wallet);

        WalletTransaction tx = new WalletTransaction();
        tx.setWallet(wallet);
        tx.setOrderId(order.getId());
        tx.setType(TransactionType.DEPOSIT_REFUND);
        tx.setAmount(deposit);
        tx.setBalanceBefore(before);
        tx.setBalanceAfter(after);
        tx.setDescription("Hoàn cọc đơn thuê " + order.getOrderNumber());
        walletTransactionRepository.save(tx);

        log.info("Refunded rental deposit {} VND for order #{} to user #{} (new balance: {})",
                deposit, order.getId(), buyerId, after);
    }

    public boolean hasOpenDispute(Long orderId) {
        return disputeRepository.existsByOrderIdAndStatus(orderId, DisputeStatus.OPEN);
    }

    @Transactional
    public void refundOrderPayment(Order order, String reason) {
        if (order == null || order.getId() == null) {
            return;
        }

        order = orderRepository.findByIdWithLock(order.getId())
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        if (hasOpenDispute(order.getId())) {
            throw new AppException(ErrorCode.DISPUTE_ALREADY_EXISTS);
        }
        // All order credits share this lock; never fund a full refund from already released escrow.
        if (walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_PAYOUT)
                || walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.DEPOSIT_REFUND)) {
            throw new AppException(ErrorCode.ORDER_REFUND_REQUIRES_RECONCILIATION);
        }

        if (order.getPaymentStatus() != PaymentStatus.PAID) {
            log.info("Order #{} is not PAID (status: {}), skipping cancellation refund", order.getId(), order.getPaymentStatus());
            return;
        }

        BigDecimal total = (order.getPriceSnapshot() != null ? order.getPriceSnapshot() : BigDecimal.ZERO)
                .add(order.getDepositAmount() != null ? order.getDepositAmount() : BigDecimal.ZERO);
        if (total.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }

        if (walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_REFUND)) {
            log.warn("Order refund already processed for order #{}", order.getId());
            return;
        }

        Long buyerId = order.getBuyer().getId();
        getOrCreateWallet(buyerId);
        Wallet wallet = walletRepository.findByUserIdWithLock(buyerId)
                .orElseThrow(() -> new AppException(ErrorCode.WALLET_NOT_FOUND));

        BigDecimal before = wallet.getBalance();
        BigDecimal after = before.add(total);
        wallet.setBalance(after);
        walletRepository.save(wallet);

        WalletTransaction tx = new WalletTransaction();
        tx.setWallet(wallet);
        tx.setOrderId(order.getId());
        tx.setType(TransactionType.ORDER_REFUND);
        tx.setAmount(total);
        tx.setBalanceBefore(before);
        tx.setBalanceAfter(after);
        tx.setDescription((reason != null && !reason.isBlank() ? reason : "Hoàn tiền đơn hàng") + " " + order.getOrderNumber());
        walletTransactionRepository.save(tx);
        order.setPaymentStatus(PaymentStatus.REFUNDED);
        order.setRefundedAt(java.time.LocalDateTime.now());
        orderRepository.save(order);

        log.info("Refunded order payment {} VND for order #{} to buyer #{} (new balance: {})",
                total, order.getId(), buyerId, after);
    }

    @Transactional
    public PayoutRequestResponse requestWithdrawal(String username, WithdrawalRequestDto request) {
        User user = (request.getRequestId() == null ? userRepository.findByUsername(username)
                : userRepository.findByUsernameWithLock(username))
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        // Serialize retries across instances until the first transaction commits.
        if (request.getRequestId() != null) {
            var prior = payoutRequestRepository.findByUserIdAndRequestId(user.getId(), request.getRequestId());
            if (prior.isPresent()) {
                PayoutRequest payout = prior.get();
                if (request.getAmount() == null || payout.getAmount().compareTo(request.getAmount()) != 0
                        || !withdrawalTarget(request).equals(payout.getRequestTarget())) {
                    throw new AppException(ErrorCode.WITHDRAWAL_REQUEST_CONFLICT);
                }
                return mapToPayoutResponse(payout);
            }
            return doRequestWithdrawal(user, username, request);
        }

        // Legacy clients without a request ID retain the in-flight guard.
        String idempotencyKey = "withdraw:user:" + user.getId();
        idempotencyService.acquireOrThrow(idempotencyKey, java.time.Duration.ofSeconds(10));

        try {
            return doRequestWithdrawal(user, username, request);
        } finally {
            idempotencyService.release(idempotencyKey);
        }
    }

    private String withdrawalTarget(WithdrawalRequestDto request) {
        return request.getBankAccountId() + ":" + request.getRefundTransactionId();
    }

    private PayoutRequestResponse doRequestWithdrawal(User user, String username, WithdrawalRequestDto request) {
        BigDecimal minWithdrawal = systemSettingService.getMinWithdrawalAmount();
        BigDecimal amount = request.getAmount();
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 0 || amount.compareTo(minWithdrawal) < 0) {
            throw new AppException(ErrorCode.INVALID_WITHDRAWAL_AMOUNT,
                    String.format("Số tiền rút tối thiểu là %,d VNĐ", minWithdrawal.longValue()));
        }

        UserBankAccount bankAccount;
        if (request.getBankAccountId() != null) {
            bankAccount = userBankAccountRepository.findByIdAndUserId(request.getBankAccountId(), user.getId())
                    .orElseThrow(() -> new AppException(ErrorCode.BANK_ACCOUNT_NOT_FOUND));
        } else {
            bankAccount = userBankAccountRepository.findByUserIdAndIsDefaultTrue(user.getId())
                    .orElseThrow(() -> new AppException(ErrorCode.BANK_ACCOUNT_NOT_FOUND));
        }

        getOrCreateWallet(user.getId());
        Wallet wallet = walletRepository.findByUserIdWithLock(user.getId())
                .orElseThrow(() -> new AppException(ErrorCode.WALLET_NOT_FOUND));

        WalletTransaction refund = null;
        if (request.getRefundTransactionId() != null) {
            refund = walletTransactionRepository.findById(request.getRefundTransactionId())
                    .orElseThrow(() -> new AppException(ErrorCode.INVALID_PAYOUT));
            if (!wallet.getId().equals(refund.getWallet().getId()) || refund.getPayoutRequestId() != null
                    || (refund.getType() != TransactionType.ORDER_REFUND && refund.getType() != TransactionType.DEPOSIT_REFUND)
                    || amount.compareTo(refund.getAmount()) != 0) {
                throw new AppException(ErrorCode.INVALID_PAYOUT);
            }
        }
        if (wallet.getBalance().compareTo(amount) < 0) {
            throw new AppException(ErrorCode.INSUFFICIENT_WALLET_BALANCE);
        }

        BigDecimal before = wallet.getBalance();
        BigDecimal after = before.subtract(amount);
        wallet.setBalance(after);
        wallet.setFrozenBalance(wallet.getFrozenBalance().add(amount));
        walletRepository.save(wallet);

        PayoutRequest payout = new PayoutRequest();
        payout.setUser(user);
        if (request.getRequestId() != null) {
            payout.setRequestId(request.getRequestId());
            payout.setRequestTarget(withdrawalTarget(request));
        }
        payout.setAmount(amount);
        payout.setBankCode(bankAccount.getBankCode());
        payout.setAccountNumber(bankAccount.getAccountNumber());
        payout.setAccountName(bankAccount.getAccountName());
        payout.setStatus(PayoutStatus.PENDING);
        payout = payoutRequestRepository.save(payout);
        if (refund != null) {
            refund.setPayoutRequestId(payout.getId());
        }

        WalletTransaction tx = new WalletTransaction();
        tx.setWallet(wallet);
        tx.setPayoutRequestId(payout.getId());
        tx.setType(TransactionType.WITHDRAWAL);
        tx.setAmount(amount.negate());
        tx.setBalanceBefore(before);
        tx.setBalanceAfter(after);
        tx.setDescription("Rút tiền về " + bankAccount.getBankCode() + " - " + bankAccount.getAccountNumber());
        walletTransactionRepository.save(tx);

        log.info("User {} requested withdrawal of {} VND (payoutRequestId={})",
                username, amount, payout.getId());

        return mapToPayoutResponse(payout);
    }

    @Transactional(readOnly = true)
    public Page<WalletTransactionResponse> getTransactions(String username, Pageable pageable) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        Wallet wallet = walletRepository.findByUserId(user.getId())
                .orElseGet(() -> new Wallet(user));

        if (wallet.getId() == null) {
            return Page.empty(pageable);
        }

        return walletTransactionRepository.findByWalletIdOrderByCreatedAtDesc(wallet.getId(), pageable)
                .map(this::mapToTransactionResponse);
    }

    @Transactional(readOnly = true)
    public Page<PayoutRequestResponse> getMyPayoutRequests(String username, Pageable pageable) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        return payoutRequestRepository.findByUserIdOrderByCreatedAtDesc(user.getId(), pageable)
                .map(this::mapToPayoutResponse);
    }

    @Transactional(readOnly = true)
    public List<UserBankAccountResponse> getBankAccounts(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        return userBankAccountRepository.findByUserId(user.getId()).stream()
                .map(this::mapToBankAccountResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public UserBankAccountResponse saveBankAccount(String username, UserBankAccountRequest request) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        List<UserBankAccount> existing = userBankAccountRepository.findByUserId(user.getId());
        boolean shouldBeDefault = request.isDefault() || existing.isEmpty();

        if (shouldBeDefault) {
            for (UserBankAccount acc : existing) {
                if (acc.isDefault()) {
                    acc.setDefault(false);
                    userBankAccountRepository.save(acc);
                }
            }
        }

        UserBankAccount account = new UserBankAccount();
        account.setUser(user);
        account.setBankCode(request.getBankCode().trim().toUpperCase());
        account.setBankName(request.getBankName());
        account.setAccountNumber(request.getAccountNumber().trim());
        account.setAccountName(normalizeAccountName(request.getAccountName()));
        account.setDefault(shouldBeDefault);

        account = userBankAccountRepository.save(account);
        return mapToBankAccountResponse(account);
    }

    @Transactional
    public void deleteBankAccount(String username, Long accountId) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        UserBankAccount account = userBankAccountRepository.findByIdAndUserId(accountId, user.getId())
                .orElseThrow(() -> new AppException(ErrorCode.BANK_ACCOUNT_NOT_FOUND));
        userBankAccountRepository.delete(account);
    }

    private WalletTransactionResponse mapToTransactionResponse(WalletTransaction tx) {
        WalletTransactionResponse res = new WalletTransactionResponse();
        res.setId(tx.getId());
        res.setOrderId(tx.getOrderId());
        res.setPayoutRequestId(tx.getPayoutRequestId());
        res.setType(tx.getType());
        res.setAmount(tx.getAmount());
        res.setBalanceBefore(tx.getBalanceBefore());
        res.setBalanceAfter(tx.getBalanceAfter());
        res.setDescription(tx.getDescription());
        res.setCreatedAt(tx.getCreatedAt());
        return res;
    }

    private UserBankAccountResponse mapToBankAccountResponse(UserBankAccount acc) {
        UserBankAccountResponse res = new UserBankAccountResponse();
        res.setId(acc.getId());
        res.setBankCode(acc.getBankCode());
        res.setBankName(acc.getBankName());
        res.setAccountNumber(acc.getAccountNumber());
        res.setAccountName(acc.getAccountName());
        res.setDefault(acc.isDefault());
        res.setCreatedAt(acc.getCreatedAt());
        return res;
    }

    private String normalizeAccountName(String raw) {
        if (raw == null) return "";
        String normalized = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .trim()
                .replaceAll("\\s+", " ");
        return normalized.toUpperCase(java.util.Locale.ROOT);
    }

    public PayoutRequestResponse mapToPayoutResponse(PayoutRequest p) {
        PayoutRequestResponse res = new PayoutRequestResponse();
        res.setId(p.getId());
        res.setUserId(p.getUser().getId());
        res.setUsername(p.getUser().getUsername());
        res.setFullName(p.getUser().getFullName());
        res.setAmount(p.getAmount());
        res.setBankCode(p.getBankCode());
        res.setAccountNumber(p.getAccountNumber());
        res.setAccountName(p.getAccountName());
        res.setStatus(p.getStatus());
        res.setReferenceCode(p.getReferenceCode());
        res.setAdminNote(p.getAdminNote());
        if (p.getProcessedBy() != null) {
            res.setProcessedByName(p.getProcessedBy().getFullName());
        }
        res.setProcessedAt(p.getProcessedAt());
        res.setCreatedAt(p.getCreatedAt());
        return res;
    }
}
