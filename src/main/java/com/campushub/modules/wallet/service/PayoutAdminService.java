package com.campushub.modules.wallet.service;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.notification.service.NotificationService;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.campushub.modules.wallet.dto.AdminPayoutActionRequest;
import com.campushub.modules.wallet.dto.PayoutRequestResponse;
import com.campushub.modules.wallet.entity.PayoutRequest;
import com.campushub.modules.wallet.entity.Wallet;
import com.campushub.modules.wallet.entity.WalletTransaction;
import com.campushub.modules.wallet.enums.PayoutStatus;
import com.campushub.modules.wallet.enums.TransactionType;
import com.campushub.modules.wallet.repository.PayoutRequestRepository;
import com.campushub.modules.wallet.repository.WalletRepository;
import com.campushub.modules.wallet.repository.WalletTransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Service
public class PayoutAdminService {

    private static final Logger log = LoggerFactory.getLogger(PayoutAdminService.class);

    private final PayoutRequestRepository payoutRequestRepository;
    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;
    private final UserRepository userRepository;
    private final WalletService walletService;
    private final NotificationService notificationService;

    public PayoutAdminService(
            PayoutRequestRepository payoutRequestRepository,
            WalletRepository walletRepository,
            WalletTransactionRepository walletTransactionRepository,
            UserRepository userRepository,
            WalletService walletService,
            NotificationService notificationService
    ) {
        this.payoutRequestRepository = payoutRequestRepository;
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
        this.userRepository = userRepository;
        this.walletService = walletService;
        this.notificationService = notificationService;
    }

    @Transactional(readOnly = true)
    public Page<PayoutRequestResponse> getPayoutRequests(PayoutStatus status, Pageable pageable) {
        if (status != null) {
            return payoutRequestRepository.findByStatusOrderByCreatedAtAsc(status, pageable)
                    .map(walletService::mapToPayoutResponse);
        }
        return payoutRequestRepository.findAll(pageable)
                .map(walletService::mapToPayoutResponse);
    }

    @Transactional
    public PayoutRequestResponse approvePayout(Long payoutRequestId, String adminUsername, AdminPayoutActionRequest request) {
        User admin = userRepository.findByUsername(adminUsername)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        PayoutRequest payout = payoutRequestRepository.findByIdWithLock(payoutRequestId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYOUT_REQUEST_NOT_FOUND));

        if (payout.getStatus() != PayoutStatus.PENDING) {
            throw new AppException(ErrorCode.PAYOUT_ALREADY_PROCESSED);
        }

        if (request == null || request.getReferenceCode() == null || request.getReferenceCode().isBlank()
                || request.getReferenceCode().trim().length() > 64) {
            throw new AppException(ErrorCode.INVALID_PAYOUT, "Cần mã giao dịch hợp lệ");
        }
        requireIndependentApprover(payout, admin);
        return complete(payout, admin, request);
    }

    private void requireIndependentApprover(PayoutRequest payout, User admin) {
        if (admin.getId().equals(payout.getUser().getId())) {
            throw new AppException(ErrorCode.UNAUTHORIZED_ACTION, "Không thể tự duyệt yêu cầu rút tiền của mình");
        }
    }

    private PayoutRequestResponse complete(PayoutRequest payout, User admin, AdminPayoutActionRequest request) {
        Wallet wallet = walletRepository.findByUserIdWithLock(payout.getUser().getId())
                .orElseThrow(() -> new AppException(ErrorCode.WALLET_NOT_FOUND));

        BigDecimal currentFrozen = wallet.getFrozenBalance() != null ? wallet.getFrozenBalance() : BigDecimal.ZERO;
        BigDecimal newFrozen = currentFrozen.subtract(payout.getAmount());
        if (newFrozen.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Frozen balance below payout amount");
        }
        wallet.setFrozenBalance(newFrozen);
        walletRepository.save(wallet);

        payout.setStatus(PayoutStatus.COMPLETED);
        if (request != null && request.getReferenceCode() != null && !request.getReferenceCode().isBlank()) {
            payout.setReferenceCode(request.getReferenceCode().trim());
        }
        if (request != null && request.getNote() != null) {
            payout.setAdminNote(request.getNote().trim());
        }
        payout.setProcessedBy(admin);
        payout.setProcessedAt(LocalDateTime.now());
        payout = payoutRequestRepository.save(payout);

        notificationService.createNotification(
                payout.getUser(),
                "Yêu cầu rút tiền đã được duyệt",
                String.format("Yêu cầu rút %,.0f VNĐ về tài khoản %s (%s) đã được xử lý thành công.%s",
                        payout.getAmount(), payout.getAccountNumber(), payout.getBankCode(),
                        payout.getReferenceCode() != null ? " Mã GD: " + payout.getReferenceCode() : ""),
                "PAYOUT_APPROVED",
                "WALLET",
                payout.getId()
        );

        log.info("Admin {} approved payout request #{} (amount={} VND, ref={})",
                admin.getUsername(), payout.getId(), payout.getAmount(), payout.getReferenceCode());

        return walletService.mapToPayoutResponse(payout);
    }

    @Transactional
    public PayoutRequestResponse rejectPayout(Long payoutRequestId, String adminUsername, AdminPayoutActionRequest request) {
        User admin = userRepository.findByUsername(adminUsername)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        PayoutRequest payout = payoutRequestRepository.findByIdWithLock(payoutRequestId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYOUT_REQUEST_NOT_FOUND));

        if (payout.getStatus() != PayoutStatus.PENDING) {
            throw new AppException(ErrorCode.PAYOUT_ALREADY_PROCESSED);
        }

        return refund(payout, admin, request);
    }

    private PayoutRequestResponse refund(PayoutRequest payout, User admin, AdminPayoutActionRequest request) {
        Wallet wallet = walletRepository.findByUserIdWithLock(payout.getUser().getId())
                .orElseThrow(() -> new AppException(ErrorCode.WALLET_NOT_FOUND));

        BigDecimal before = wallet.getBalance();
        BigDecimal currentFrozen = wallet.getFrozenBalance() != null ? wallet.getFrozenBalance() : BigDecimal.ZERO;
        BigDecimal newFrozen = currentFrozen.subtract(payout.getAmount());
        if (newFrozen.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Frozen balance below payout amount");
        }
        wallet.setFrozenBalance(newFrozen);

        BigDecimal after = before.add(payout.getAmount());
        wallet.setBalance(after);
        walletRepository.save(wallet);

        payout.setStatus(PayoutStatus.REJECTED);
        String note = (request != null && request.getNote() != null) ? request.getNote().trim() : "Từ chối yêu cầu rút tiền";
        payout.setAdminNote(note);
        payout.setProcessedBy(admin);
        payout.setProcessedAt(LocalDateTime.now());
        payout = payoutRequestRepository.save(payout);

        WalletTransaction tx = new WalletTransaction();
        tx.setWallet(wallet);
        tx.setPayoutRequestId(payout.getId());
        tx.setType(TransactionType.WITHDRAWAL_REFUND);
        tx.setAmount(payout.getAmount());
        tx.setBalanceBefore(before);
        tx.setBalanceAfter(after);
        tx.setDescription("Hoàn tiền yêu cầu rút tiền bị từ chối: " + note);
        walletTransactionRepository.save(tx);

        notificationService.createNotification(
                payout.getUser(),
                "Yêu cầu rút tiền bị từ chối",
                String.format("Yêu cầu rút %,.0f VNĐ bị từ chối. Lý do: %s. Số tiền đã được hoàn trả về số dư khả dụng.",
                        payout.getAmount(), note),
                "PAYOUT_REJECTED",
                "WALLET",
                payout.getId()
        );

        log.info("Admin {} rejected payout request #{} (amount={} VND, reason={})",
                admin.getUsername(), payout.getId(), payout.getAmount(), note);

        return walletService.mapToPayoutResponse(payout);
    }

    @Transactional
    public PayoutRequestResponse queue(Long id, String username, AdminPayoutActionRequest request) {
        PayoutRequest payout = payoutRequestRepository.findByIdWithLock(id)
                .orElseThrow(() -> new AppException(ErrorCode.PAYOUT_REQUEST_NOT_FOUND));
        if (payout.getStatus() != PayoutStatus.PENDING) {
            throw new AppException(ErrorCode.PAYOUT_ALREADY_PROCESSED);
        }
        User admin = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        requireIndependentApprover(payout, admin);
        PayOsTransfers.validate(payout);
        Wallet wallet = walletRepository.findByUserIdWithLock(payout.getUser().getId())
                .orElseThrow(() -> new AppException(ErrorCode.WALLET_NOT_FOUND));
        if (wallet.getFrozenBalance().compareTo(payout.getAmount()) < 0) {
            throw new AppException(ErrorCode.INSUFFICIENT_WALLET_BALANCE);
        }
        payout.setProcessedBy(admin);
        payout.setReferenceCode("CH-" + java.util.UUID.randomUUID());
        payout.setAdminNote(request == null ? null : request.getNote());
        payout.setStatus(PayoutStatus.PROCESSING);
        return walletService.mapToPayoutResponse(payout);
    }

    @Transactional
    public void settle(Long id, String reference, boolean succeeded) {
        PayoutRequest payout = payoutRequestRepository.findByIdWithLock(id).orElseThrow();
        if (payout.getStatus() != PayoutStatus.PROCESSING || !reference.equals(payout.getReferenceCode())) {
            return;
        }
        if (succeeded) {
            complete(payout, payout.getProcessedBy(), null);
        } else {
            AdminPayoutActionRequest failure = new AdminPayoutActionRequest();
            failure.setNote("PayOS xác nhận chuyển khoản không thành công");
            refund(payout, payout.getProcessedBy(), failure);
        }
    }
}
