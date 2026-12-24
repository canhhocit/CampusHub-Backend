package com.campushub.modules.order.service;

import com.campushub.common.exception.*;
import com.campushub.modules.order.entity.*;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.dispute.enums.DisputeStatus;
import com.campushub.modules.dispute.repository.OrderDisputeRepository;
import com.campushub.modules.notification.service.NotificationService;
import com.campushub.modules.wallet.service.WalletService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;

@Service
public class RentalSettlement {
    private final OrderRepository orders;
    private final WalletService wallets;
    private final OrderDisputeRepository disputes;
    private final NotificationService notifications;

    public RentalSettlement(OrderRepository orders, WalletService wallets, OrderDisputeRepository disputes,
                            NotificationService notifications) {
        this.orders = orders;
        this.wallets = wallets;
        this.disputes = disputes;
        this.notifications = notifications;
    }

    @Transactional
    public void inspect(Long id, String owner) {
        Order order = orders.findByIdWithLock(id).orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        if (owner != null && !order.getSeller().getUsername().equals(owner)) {
            throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
        }
        if (order.getOrderType() != OrderType.RENTAL || order.getPaymentStatus() != PaymentStatus.PAID) {
            throw new AppException(ErrorCode.INVALID_ORDER_STATUS);
        }
        if (order.inspectionClosedAt != null) return;
        if (owner == null && order.getStatus() != OrderStatus.COMPLETED) {
            remind(order);
            return;
        }
        if (!order.awaitingInspection() || order.getStatus() != OrderStatus.COMPLETED
                || disputes.existsByOrderIdAndStatus(id, DisputeStatus.OPEN)) {
            throw new AppException(ErrorCode.INVALID_ORDER_STATUS);
        }
        Instant now = Instant.now();
        if (owner == null && now.isBefore(order.inspectionDeadline)) return;
        order.inspectionClosedAt = now;
        wallets.creditOrderPayout(order);
        wallets.refundRentalDeposit(order);
        notifyBoth(order, "Đã quyết toán tiền thuê và hoàn cọc");
    }

    private void remind(Order order) {
        LocalDateTime now = LocalDateTime.now();
        if ((order.getStatus() == OrderStatus.RENTING || order.getStatus() == OrderStatus.AWAITING_RETURN_DEPOSIT)
                && !order.overdueAlerted && order.getReturnDepositAt() == null && order.getDueReturnAt() != null
                && now.isAfter(order.getDueReturnAt())) {
            order.overdueAlerted = true;
            notifyBoth(order, "Quá hạn trả đồ. Vui lòng trả đồ hoặc báo sự cố");
        } else if (order.getStatus() == OrderStatus.READY_FOR_RETURN_PICKUP && !order.collectionAlerted
                && order.getReturnDepositAt() != null && !now.isBefore(order.getReturnDepositAt().plusHours(24))) {
            order.collectionAlerted = true;
            notifyBoth(order, "Đồ đã gửi trả hơn 24 giờ. Chủ đồ vui lòng đến nhận");
        }
    }

    private void notifyBoth(Order o, String text) {
        for (var user : java.util.List.of(o.getBuyer(), o.getSeller())) {
            notifications.createNotification(user, text, text + " • " + o.getOrderNumber(), "ORDER", "ORDER", o.getId());
        }
    }
}
