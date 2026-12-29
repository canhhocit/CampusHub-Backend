package com.campushub.modules.dispute.service;

import com.campushub.common.enums.Role;
import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.dispute.dto.DisputeCreateRequest;
import com.campushub.modules.dispute.dto.DisputeResolveRequest;
import com.campushub.modules.dispute.dto.DisputeResponse;
import com.campushub.modules.dispute.entity.OrderDispute;
import com.campushub.modules.dispute.enums.DisputeStatus;
import com.campushub.modules.dispute.repository.OrderDisputeRepository;
import com.campushub.modules.notification.service.NotificationService;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.entity.PaymentStatus;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.campushub.modules.wallet.service.WalletService;
import com.campushub.modules.locker.entity.Compartment;
import com.campushub.modules.locker.entity.CompartmentStatus;
import com.campushub.modules.locker.repository.CompartmentRepository;
import com.campushub.modules.marketplace.entity.Product;
import com.campushub.modules.marketplace.entity.ProductStatus;
import com.campushub.modules.marketplace.repository.ProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.campushub.modules.dispute.entity.DisputeNote;
import com.campushub.modules.order.entity.OrderType;
import java.math.BigDecimal;
import java.time.Instant;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class DisputeService {

    private static final Logger log = LoggerFactory.getLogger(DisputeService.class);

    private final OrderDisputeRepository disputeRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final WalletService walletService;
    private final NotificationService notificationService;
    private final CompartmentRepository compartmentRepository;
    private final ProductRepository productRepository;
    private final com.campushub.modules.dispute.repository.DisputeNoteRepository notes;
    private final com.campushub.modules.wallet.repository.WalletTransactionRepository transactions;

    public DisputeService(OrderDisputeRepository disputeRepository,
                          OrderRepository orderRepository,
                          UserRepository userRepository,
                          WalletService walletService,
                          NotificationService notificationService,
                          CompartmentRepository compartmentRepository,
                          ProductRepository productRepository,
                          com.campushub.modules.dispute.repository.DisputeNoteRepository notes,
                          com.campushub.modules.wallet.repository.WalletTransactionRepository transactions) {
        this.notes = notes;
        this.transactions = transactions;
        this.disputeRepository = disputeRepository;
        this.orderRepository = orderRepository;
        this.userRepository = userRepository;
        this.walletService = walletService;
        this.notificationService = notificationService;
        this.compartmentRepository = compartmentRepository;
        this.productRepository = productRepository;
    }

    @Transactional
    public DisputeResponse createDispute(Long orderId, DisputeCreateRequest request, String buyerUsername) {
        Order order = orderRepository.findByIdWithLock(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));

        boolean buyer = order.getBuyer().getUsername().equals(buyerUsername);
        if (!buyer && !order.getSeller().getUsername().equals(buyerUsername)) {
            throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
        }

        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.REJECTED || order.getStatus() == OrderStatus.EXPIRED) {
            throw new AppException(ErrorCode.DISPUTE_NOT_ALLOWED, "Không thể khiếu nại đơn hàng đã bị hủy hoặc hết hạn");
        }

        if (order.getPaymentStatus() != PaymentStatus.PAID) throw new AppException(ErrorCode.INVALID_PAYMENT_STATUS);
        boolean late = order.inspectionClosedAt != null
                || (order.inspectionDeadline != null && !java.time.Instant.now().isBefore(order.inspectionDeadline))
                || transactions.existsByOrderIdAndType(orderId, com.campushub.modules.wallet.enums.TransactionType.ORDER_PAYOUT)
                || transactions.existsByOrderIdAndType(orderId, com.campushub.modules.wallet.enums.TransactionType.DEPOSIT_REFUND);
        if (disputeRepository.existsByOrderIdAndStatus(orderId, DisputeStatus.OPEN)
                || disputeRepository.existsByOrderIdAndStatus(orderId, DisputeStatus.RECONCILIATION_REQUIRED)) {
            throw new AppException(ErrorCode.DISPUTE_ALREADY_EXISTS);
        }

        OrderDispute dispute = new OrderDispute();
        dispute.setOrder(order);
        dispute.setCreator(buyer ? order.getBuyer() : order.getSeller());
        dispute.setReason(request.getReason());
        dispute.setDescription(request.getDescription().trim());
        if (request.getProofImageUrl() != null && !request.getProofImageUrl().isBlank()) {
            dispute.setProofImageUrl(request.getProofImageUrl().trim());
        }
        dispute.setStatus(late ? DisputeStatus.RECONCILIATION_REQUIRED : DisputeStatus.OPEN);
        dispute.responseUntil = java.time.Instant.now().plus(java.time.Duration.ofHours(48));

        // Auto-isolate compartment if EMPTY_COMPARTMENT
        if (!late && request.getReason() == com.campushub.modules.dispute.enums.DisputeReason.EMPTY_COMPARTMENT) {
            Compartment comp = lockOwnedCompartment(order);
            if (comp != null) {
                comp.setStatus(CompartmentStatus.ERROR);
                compartmentRepository.save(comp);
                log.warn("Auto-isolated compartment #{} ({}) due to EMPTY_COMPARTMENT dispute #{} on order #{}",
                        comp.getId(), comp.getCode(), dispute.getId(), order.getId());
            }
        }

        dispute = disputeRepository.save(dispute);
        log.info("User {} created dispute #{} for order #{}", buyerUsername, dispute.getId(), order.getId());

        notificationService.createNotification(dispute.getCreator(), "Đã ghi nhận phản ánh",
                late ? "Yêu cầu sẽ được đối soát riêng, không tự động thu hồi tiền." :
                        "Tiền đang được giữ. Vui lòng bổ sung bằng chứng trong 48 giờ.",
                "DISPUTE_OPENED", "ORDER", orderId);
        notificationService.createNotification(
                buyer ? order.getSeller() : order.getBuyer(),
                "Đơn hàng bị khiếu nại",
                String.format("Đối tác đã gửi khiếu nại cho đơn hàng %s. Lý do: %s. Đội ngũ quản trị viên sẽ xem xét bằng chứng.",
                        order.getOrderNumber(), request.getReason().getDescription()),
                "DISPUTE_OPENED",
                "ORDER",
                order.getId()
        );

        return mapToResponse(dispute);
    }

    @Transactional(readOnly = true)
    public List<DisputeResponse> getDisputesByOrder(Long orderId, String username) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));

        boolean isBuyer = order.getBuyer().getUsername().equals(username);
        boolean isSeller = order.getSeller().getUsername().equals(username);
        User currentUser = userRepository.findByUsername(username).orElse(null);
        boolean isAdmin = currentUser != null && currentUser.getRole() == com.campushub.common.enums.Role.ADMIN;

        if (!isBuyer && !isSeller && !isAdmin) {
            throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
        }

        return disputeRepository.findByOrderIdOrderByCreatedAtDesc(orderId).stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Page<DisputeResponse> getAdminDisputes(DisputeStatus status, Pageable pageable) {
        if (status != null) {
            return disputeRepository.findByStatusOrderByCreatedAtDesc(status, pageable)
                    .map(this::mapToResponse);
        }
        return disputeRepository.findAllByOrderByCreatedAtDesc(pageable)
                .map(this::mapToResponse);
    }

    @Transactional
    public DisputeResponse resolveDispute(Long disputeId, DisputeResolveRequest request, String adminUsername) {
        User admin = userRepository.findByUsername(adminUsername)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (admin.getRole() != Role.ADMIN) {
            throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
        }

        // Do not load the dispute entity before waiting on the order lock: its status could go stale.
        Long orderId = disputeRepository.findOrderIdById(disputeId)
                .orElseThrow(() -> new AppException(ErrorCode.DISPUTE_NOT_FOUND));
        Order order = orderRepository.findByIdWithLock(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        OrderDispute dispute = disputeRepository.findById(disputeId)
                .orElseThrow(() -> new AppException(ErrorCode.DISPUTE_NOT_FOUND));

        if (dispute.getStatus() == DisputeStatus.RECONCILIATION_REQUIRED)
            throw new AppException(ErrorCode.ORDER_REFUND_REQUIRES_RECONCILIATION);
        if (dispute.getStatus() != DisputeStatus.OPEN) {
            throw new AppException(ErrorCode.DISPUTE_ALREADY_RESOLVED);
        }

        DisputeStatus resolution = request.getResolution();
        if (resolution != DisputeStatus.RESOLVED_REFUND_BUYER
                && resolution != DisputeStatus.RESOLVED_PAYOUT_SELLER) {
            throw new AppException(ErrorCode.DISPUTE_NOT_ALLOWED, "A final buyer-refund or seller-favor resolution is required");
        }
        if (resolution == DisputeStatus.RESOLVED_REFUND_BUYER && order.getPaymentStatus() != PaymentStatus.PAID) {
            throw new AppException(ErrorCode.INVALID_PAYMENT_STATUS);
        }
        boolean historicalOrder = order.getStatus() == OrderStatus.COMPLETED;
        Compartment ownedCompartment = Boolean.TRUE.equals(request.getReleaseCompartment())
                ? lockOwnedCompartment(order) : null;
        if (historicalOrder && order.getOrderType() == OrderType.RENTAL) order.inspectionClosedAt = Instant.now();
        dispute.setStatus(resolution);
        dispute.setAdminNote(request.getAdminNote() != null ? request.getAdminNote().trim() : null);
        dispute.setResolvedBy(admin);
        dispute.setResolvedAt(LocalDateTime.now());

        if (resolution == DisputeStatus.RESOLVED_REFUND_BUYER) {
            disputeRepository.saveAndFlush(dispute);
            // Refund buyer and synchronize order/product lifecycle
            walletService.refundOrderPayment(order, "Hoàn tiền do khiếu nại được chấp thuận: " + dispute.getReason().getDescription());

            order.setRefundedAt(LocalDateTime.now());
            order.setEncryptedPickupCode(null);
            order.setPickupCodeHash(null);
            order.setEncryptedReturnPickupCode(null);
            order.setReturnPickupCodeHash(null);
            if (order.getStatus() != OrderStatus.CANCELLED
                    && order.getStatus() != OrderStatus.REJECTED
                    && order.getStatus() != OrderStatus.EXPIRED) {
                order.setStatus(OrderStatus.CANCELLED);
                order.setCancelledAt(LocalDateTime.now());
            }
            orderRepository.save(order);

            if (!historicalOrder && order.getProduct() != null) {
                Product disputedProduct = productRepository.findByIdWithLock(order.getProduct().getId())
                        .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));
                boolean reservedElsewhere = orderRepository.hasProductReservation(disputedProduct.getId(), List.of(
                        OrderStatus.PENDING_SELLER, OrderStatus.AWAITING_DEPOSIT, OrderStatus.READY_FOR_PICKUP,
                        OrderStatus.RENTING, OrderStatus.AWAITING_RETURN_DEPOSIT, OrderStatus.READY_FOR_RETURN_PICKUP));
                if (!reservedElsewhere && (disputedProduct.getStatus() == ProductStatus.RENTED || disputedProduct.getStatus() == ProductStatus.SOLD)) {
                    disputedProduct.setStatus(ProductStatus.HIDDEN);
                    productRepository.save(disputedProduct);
                }
            }

            notificationService.createNotification(
                    order.getBuyer(),
                    "Đã hoàn tiền đơn hàng",
                    String.format("Khiếu nại cho đơn hàng %s đã được duyệt. Tiền đã được hoàn về ví của bạn.", order.getOrderNumber()),
                    "DISPUTE_RESOLVED",
                    "ORDER",
                    order.getId()
            );

            notificationService.createNotification(
                    order.getSeller(),
                    "Kết quả giải quyết khiếu nại",
                    String.format("Khiếu nại cho đơn hàng %s đã được giải quyết: Hoàn tiền cho người mua.", order.getOrderNumber()),
                    "DISPUTE_RESOLVED",
                    "ORDER",
                    order.getId()
            );
        } else if (resolution == DisputeStatus.RESOLVED_PAYOUT_SELLER) {
            // Flush the closed dispute before checking the wallet hold; unfinished orders remain unpaid.
            disputeRepository.saveAndFlush(dispute);
            if (order.getStatus() == OrderStatus.COMPLETED) {
                walletService.creditOrderPayout(order);
                walletService.refundRentalDeposit(order);
            }
            String outcome = "Đơn " + order.getOrderNumber() + " • " + describeOutcome(dispute)
                    + ". " + dispute.getAdminNote();
            notificationService.createNotification(
                    order.getBuyer(),
                    "Kết quả giải quyết khiếu nại",
                    outcome,
                    "DISPUTE_RESOLVED",
                    "ORDER",
                    order.getId()
            );

            notificationService.createNotification(
                    order.getSeller(),
                    "Khiếu nại đã được giải quyết",
                    outcome,
                    "DISPUTE_RESOLVED",
                    "ORDER",
                    order.getId()
            );
        }

        if (ownedCompartment != null && currentCompartment(order) == null) {
            if (ownedCompartment.getStatus() == CompartmentStatus.ERROR || ownedCompartment.getStatus() == CompartmentStatus.OUT_OF_SERVICE) {
                ownedCompartment.setStatus(CompartmentStatus.AVAILABLE);
                compartmentRepository.save(ownedCompartment);
                log.info("Admin released isolated compartment #{} ({}) back to AVAILABLE after resolving dispute #{}",
                        ownedCompartment.getId(), ownedCompartment.getCode(), dispute.getId());
            }
        }

        dispute = disputeRepository.save(dispute);
        log.info("Admin {} resolved dispute #{} with status {}", adminUsername, dispute.getId(), resolution);

        return mapToResponse(dispute);
    }

    private OrderDispute lockedCase(Long id, String actor, boolean adminOnly) {
        Long orderId = disputeRepository.findOrderIdById(id).orElseThrow(() -> new AppException(ErrorCode.DISPUTE_NOT_FOUND));
        Order o = orderRepository.findByIdWithLock(orderId).orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        boolean participant = actor.equals(o.getBuyer().getUsername()) || actor.equals(o.getSeller().getUsername());
        if ((adminOnly && participant) || (!participant && userRepository.findByUsername(actor)
                .map(User::getRole).orElse(null) != Role.ADMIN)) throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
        return disputeRepository.findById(id).orElseThrow(() -> new AppException(ErrorCode.DISPUTE_NOT_FOUND));
    }

    private void requireActive(OrderDispute d) {
        if (d.getStatus() != DisputeStatus.OPEN && d.getStatus() != DisputeStatus.RECONCILIATION_REQUIRED)
            throw new AppException(ErrorCode.DISPUTE_ALREADY_RESOLVED);
    }

    private DisputeNote recordNote(Long id, String actor, String body) {
        DisputeNote n = new DisputeNote();
        n.disputeId = id;
        n.author = actor;
        n.body = body;
        return notes.save(n);
    }

    @Transactional
    public List<DisputeNote> history(Long id, String actor) {
        lockedCase(id, actor, false);
        log.info("Dispute notes viewed case={} user={}", id, actor);
        return notes.findByDisputeIdOrderById(id);
    }

    @Transactional
    public DisputeNote image(Long id, Long noteId, String actor) {
        lockedCase(id, actor, false);
        log.info("Evidence viewed case={} note={} user={}", id, noteId, actor);
        return notes.findById(noteId).filter(n -> id.equals(n.disputeId) && n.image != null)
                .orElseThrow(() -> new AppException(ErrorCode.DISPUTE_NOT_FOUND));
    }

    @Transactional
    public DisputeNote evidence(Long id, String actor, String body, String key, byte[] image) {
        var d = lockedCase(id, actor, false);
        if (key == null || key.isBlank() || key.length() > 100 || body.isBlank() || body.length() > 2000)
            throw new AppException(ErrorCode.DISPUTE_NOT_ALLOWED);
        var old = notes.findByDisputeIdAndAuthorAndRequestKey(id, actor, key);
        if (old.isPresent()) {
            if (!body.equals(old.get().body) || !java.util.Arrays.equals(image, old.get().image))
                throw new AppException(ErrorCode.STALE_PROPOSAL);
            return old.get();
        }
        requireActive(d);
        String type = null;
        if (image != null) {
            if (image.length < 8 || image.length > 3_000_000) throw new AppException(ErrorCode.DISPUTE_NOT_ALLOWED);
            if (image[0] == -1 && image[1] == -40 && image[2] == -1) type = "image/jpeg";
            else if (java.nio.ByteBuffer.wrap(image).getLong() == 0x89504e470d0a1a0aL) type = "image/png";
            else throw new AppException(ErrorCode.DISPUTE_NOT_ALLOWED);
        }
        if (d.proposalBy != null) {
            recordNote(id, actor, "Có thông tin mới. Cần lập lại đề xuất #" + d.proposalVersion);
            d.proposalBy = null;
        }
        var n = recordNote(id, actor, body);
        n.requestKey = key;
        n.image = image;
        n.mediaType = type;
        return n;
    }

    private void validateDecision(OrderDispute d, DisputeResolveRequest r) {
        Order o = d.getOrder();
        boolean late = d.getStatus() == DisputeStatus.RECONCILIATION_REQUIRED;
        boolean seller = r.getResolution() == DisputeStatus.RESOLVED_PAYOUT_SELLER;
        if (r.getAdminNote() == null || r.getAdminNote().isBlank()
                || (late ? r.getResolution() != DisputeStatus.RECONCILED
                        : !seller && r.getResolution() != DisputeStatus.RESOLVED_REFUND_BUYER))
            throw new AppException(ErrorCode.DISPUTE_NOT_ALLOWED);
        if (r.lost && (!seller || o.getOrderType() != OrderType.RENTAL
                || (o.getStatus() != OrderStatus.RENTING && o.getStatus() != OrderStatus.AWAITING_RETURN_DEPOSIT)
                || o.getReturnDepositAt() != null || o.getDueReturnAt() == null
                || !LocalDateTime.now().isAfter(o.getDueReturnAt())))
            throw new AppException(ErrorCode.DISPUTE_NOT_ALLOWED);
        if (r.compensation == null || r.verifiedDamage == null || r.compensation.signum() < 0
                || r.verifiedDamage.signum() < 0 || r.verifiedDamage.precision() - r.verifiedDamage.scale() > 10
                || r.compensation.stripTrailingZeros().scale() > 0 || r.verifiedDamage.stripTrailingZeros().scale() > 0
                || r.compensation.compareTo(o.getDepositAmount()) > 0 || r.compensation.compareTo(r.verifiedDamage) > 0
                || (r.compensation.signum() > 0 && (!seller || o.getOrderType() != OrderType.RENTAL
                    || (!r.lost && o.getStatus() != OrderStatus.COMPLETED))))
            throw new AppException(ErrorCode.INVALID_COMPENSATION);
    }

    @Transactional
    public DisputeResponse propose(Long id, DisputeResolveRequest r, String actor) {
        var d = lockedCase(id, actor, true);
        requireActive(d);
        validateDecision(d, r);
        if (d.proposalBy != null) throw new AppException(ErrorCode.STALE_PROPOSAL);
        d.proposalBy = actor;
        d.proposalResolution = r.getResolution().name();
        d.proposedOrderStatus = d.getOrder().getStatus().name();
        d.proposedCompensation = r.compensation;
        d.verifiedDamage = r.verifiedDamage;
        d.lost = r.lost;
        d.releaseRequested = Boolean.TRUE.equals(r.getReleaseCompartment());
        d.proposalNote = r.getAdminNote().trim();
        d.proposalVersion++;
        recordNote(id, actor, "Đề xuất #" + d.proposalVersion + " • " + d.proposalResolution
                + " • Thiệt hại " + r.verifiedDamage + " • Bồi thường " + r.compensation + " • " + d.proposalNote);
        return mapToResponse(d);
    }

    public record Decision(int version, boolean approve, String reason) {}

    @Transactional
    public DisputeResponse decide(Long id, Decision decision, String actor) {
        var d = lockedCase(id, actor, true);
        requireActive(d);
        if (d.proposalBy == null || d.proposalVersion != decision.version()) throw new AppException(ErrorCode.STALE_PROPOSAL);
        if (actor.equals(d.proposalBy)) throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
        if (!decision.approve()) {
            if (decision.reason() == null || decision.reason().isBlank() || decision.reason().length() > 1000)
                throw new AppException(ErrorCode.DISPUTE_NOT_ALLOWED);
            recordNote(id, actor, "Trả lại #" + decision.version() + " • " + decision.reason());
            d.proposalBy = null;
            return mapToResponse(d);
        }
        Order o = d.getOrder();
        if (!o.getStatus().name().equals(d.proposedOrderStatus)) throw new AppException(ErrorCode.STALE_PROPOSAL);
        var r = new DisputeResolveRequest();
        r.setResolution(DisputeStatus.valueOf(d.proposalResolution));
        r.setAdminNote(d.proposalNote);
        r.setReleaseCompartment(d.releaseRequested);
        r.compensation = d.proposedCompensation;
        r.verifiedDamage = d.verifiedDamage;
        r.lost = d.lost;
        validateDecision(d, r);
        recordNote(id, actor, "Duyệt đề xuất #" + decision.version());
        if (d.getStatus() == DisputeStatus.RECONCILIATION_REQUIRED) {
            d.setStatus(DisputeStatus.RECONCILED);
            d.setResolvedAt(LocalDateTime.now());
            d.setResolvedBy(userRepository.findByUsername(actor).orElseThrow());
            d.setAdminNote(d.proposalNote);
            for (User u : List.of(o.getBuyer(), o.getSeller()))
                notificationService.createNotification(u, "Kết quả đối soát", d.proposalNote, "DISPUTE_RESOLVED", "ORDER", o.getId());
            return mapToResponse(d);
        }
        if (r.lost) {
            Compartment reserved = lockOwnedCompartment(o);
            if (reserved != null && reserved.getStatus() == CompartmentStatus.RESERVED)
                reserved.setStatus(CompartmentStatus.ERROR);
            o.setReturnPickupCodeHash(null);
            o.setEncryptedReturnPickupCode(null);
            o.setStatus(OrderStatus.COMPLETED);
            o.getProduct().setStatus(ProductStatus.HIDDEN);
        }
        o.compensation = r.compensation;
        return resolveDispute(id, r, actor);
    }

    private Compartment currentCompartment(Order order) {
        return switch (order.getStatus()) {
            case AWAITING_DEPOSIT, READY_FOR_PICKUP -> order.getCompartment();
            case AWAITING_RETURN_DEPOSIT, READY_FOR_RETURN_PICKUP -> order.getReturnCompartment();
            case EXPIRED -> order.getClearedAt() == null ? order.getCompartment() : null;
            default -> null;
        };
    }

    private Compartment lockOwnedCompartment(Order order) {
        Compartment assigned = currentCompartment(order);
        if (assigned == null) {
            return null;
        }
        Compartment compartment = compartmentRepository.findByIdWithLock(assigned.getId()).orElse(null);
        if (compartment == null || compartment.getLocker() == null) {
            return null;
        }
        // Historical associations are not ownership. Include return assignments and uncleared expiry.
        boolean shared = orderRepository.findByLockerIdAndStatusIn(compartment.getLocker().getId(), List.of(
                        OrderStatus.AWAITING_DEPOSIT, OrderStatus.READY_FOR_PICKUP,
                        OrderStatus.AWAITING_RETURN_DEPOSIT, OrderStatus.READY_FOR_RETURN_PICKUP, OrderStatus.EXPIRED))
                .stream().anyMatch(other -> !other.getId().equals(order.getId())
                        && currentCompartment(other) != null
                        && currentCompartment(other).getId().equals(compartment.getId()));
        return shared ? null : compartment;
    }

    private String describeOutcome(OrderDispute dispute) {
        Order order = dispute.getOrder();
        if (dispute.getStatus() == DisputeStatus.RESOLVED_PAYOUT_SELLER
                && order.getOrderType() == OrderType.RENTAL && order.compensation.signum() > 0) {
            var money = java.text.NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag("vi-VN"));
            return "Bồi thường từ cọc " + money.format(order.compensation)
                    + " đ · Hoàn cọc " + money.format(order.getDepositAmount().subtract(order.compensation)) + " đ";
        }
        return dispute.getStatus().getDescription();
    }

    private DisputeResponse mapToResponse(OrderDispute d) {
        DisputeResponse res = new DisputeResponse();
        res.setId(d.getId());
        res.setOrderId(d.getOrder().getId());
        res.setOrderNumber(d.getOrder().getOrderNumber());
        if (d.getOrder().getProduct() != null) {
            res.setProductId(d.getOrder().getProduct().getId());
            res.setProductTitle(d.getOrder().getProduct().getTitle());
        }
        res.setTotalAmount(d.getOrder().getTotalAmount());
        res.setBuyerId(d.getOrder().getBuyer().getId());
        res.creatorUsername = d.getCreator().getUsername();
        res.orderType = d.getOrder().getOrderType().name();
        res.orderStatus = d.getOrder().getStatus().name();
        res.depositAmount = d.getOrder().getDepositAmount();
        res.sellerPayout = d.getOrder().getSellerPayout();
        res.platformFee = d.getOrder().getPlatformFee();
        res.dueReturnAt = d.getOrder().getDueReturnAt();
        res.returnDepositAt = d.getOrder().getReturnDepositAt();
        res.returnPickedUpAt = d.getOrder().getReturnPickedUpAt();
        res.responseUntil = d.responseUntil;
        res.proposalBy = d.proposalBy;
        res.proposalVersion = d.proposalVersion;
        res.proposalResolution = d.proposalResolution;
        res.proposalNote = d.proposalNote;
        res.proposedCompensation = d.proposedCompensation;
        res.verifiedDamage = d.verifiedDamage;
        res.lost = d.lost;
        res.releaseRequested = d.releaseRequested;
        res.proposedOrderStatus = d.proposedOrderStatus;
        res.setBuyerUsername(d.getOrder().getBuyer().getUsername());
        res.setBuyerFullName(d.getOrder().getBuyer().getFullName());
        res.setSellerId(d.getOrder().getSeller().getId());
        res.setSellerUsername(d.getOrder().getSeller().getUsername());
        res.setSellerFullName(d.getOrder().getSeller().getFullName());
        res.setReason(d.getReason());
        res.setReasonDescription(d.getReason().getDescription());
        res.setDescription(d.getDescription());
        res.setProofImageUrl(d.getProofImageUrl());
        res.setStatus(d.getStatus());
        res.setStatusDescription(describeOutcome(d));
        res.setAdminNote(d.getAdminNote());
        if (d.getResolvedBy() != null) {
            res.setResolvedByUsername(d.getResolvedBy().getUsername());
        }
        res.setResolvedAt(d.getResolvedAt());
        res.setCreatedAt(d.getCreatedAt());

        Compartment comp = d.getOrder().getReturnCompartment() != null ? d.getOrder().getReturnCompartment() : d.getOrder().getCompartment();
        if (comp != null) {
            res.setCompartmentId(comp.getId());
            res.setCompartmentCode(comp.getCode());
            res.setCompartmentStatus(comp.getStatus().name());
            res.setIsCompartmentIsolated(comp.getStatus() == CompartmentStatus.ERROR || comp.getStatus() == CompartmentStatus.OUT_OF_SERVICE);
            if (comp.getLocker() != null) {
                res.setLockerId(comp.getLocker().getId());
                res.setLockerName(comp.getLocker().getName());
            }
        } else if (d.getOrder().getLocker() != null) {
            res.setLockerId(d.getOrder().getLocker().getId());
            res.setLockerName(d.getOrder().getLocker().getName());
        }

        return res;
    }
}

