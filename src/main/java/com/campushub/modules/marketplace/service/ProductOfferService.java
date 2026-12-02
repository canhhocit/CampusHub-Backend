package com.campushub.modules.marketplace.service;

import com.campushub.common.enums.Role;
import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.admin.service.SystemSettingService;
import com.campushub.modules.marketplace.dto.ProductOfferCounterRequest;
import com.campushub.modules.marketplace.dto.ProductOfferCreateRequest;
import com.campushub.modules.marketplace.dto.ProductOfferResponse;
import com.campushub.modules.marketplace.entity.ListingType;
import com.campushub.modules.marketplace.entity.Product;
import com.campushub.modules.marketplace.entity.ProductOffer;
import com.campushub.modules.marketplace.entity.ProductOfferStatus;
import com.campushub.modules.marketplace.entity.ProductStatus;
import com.campushub.modules.marketplace.repository.ProductOfferRepository;
import com.campushub.modules.marketplace.repository.ProductRepository;
import com.campushub.modules.notification.service.NotificationService;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.entity.OrderType;
import com.campushub.modules.order.entity.PaymentStatus;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

@Service
public class ProductOfferService {
    private static final int MAX_COUNTERS = 2;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");
    private static final Set<ProductOfferStatus> ACTIVE_STATUSES =
            Set.of(ProductOfferStatus.PENDING, ProductOfferStatus.COUNTERED);

    private final ProductOfferRepository offerRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final SystemSettingService systemSettingService;
    private final NotificationService notificationService;

    public ProductOfferService(ProductOfferRepository offerRepository,
                               ProductRepository productRepository,
                               UserRepository userRepository,
                               OrderRepository orderRepository,
                               SystemSettingService systemSettingService,
                               NotificationService notificationService) {
        this.offerRepository = offerRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.orderRepository = orderRepository;
        this.systemSettingService = systemSettingService;
        this.notificationService = notificationService;
    }

    @Transactional
    public ProductOfferResponse create(Long productId, ProductOfferCreateRequest request, String buyerUsername) {
        User buyer = userRepository.findByUsername(buyerUsername)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (buyer.getRole() != Role.ADMIN && !buyer.isIdentityApproved()) {
            throw new AppException(ErrorCode.IDENTITY_NOT_VERIFIED);
        }

        validateAmount(request.getAmount());
        Product product = productRepository.findByIdWithLock(productId)
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));
        if (product.getStatus() != ProductStatus.ACTIVE
                || product.getOwner().getStatus() != com.campushub.common.enums.UserStatus.ACTIVE
                || product.getListingType() == ListingType.RENT) {
            throw new AppException(ErrorCode.OFFER_NOT_ALLOWED);
        }
        if (product.getOwner().getId().equals(buyer.getId())) {
            throw new AppException(ErrorCode.CANNOT_ORDER_OWN_PRODUCT);
        }
        if (offerRepository.existsActiveOffer(productId, buyer.getId(), ACTIVE_STATUSES)) {
            throw new AppException(ErrorCode.OFFER_ACTIVE_EXISTS);
        }

        ProductOffer offer = new ProductOffer();
        offer.setProduct(product);
        offer.setBuyer(buyer);
        offer.setSeller(product.getOwner());
        offer.setAmount(request.getAmount());
        offer.setStatus(ProductOfferStatus.PENDING);
        offer.setCounterCount(0);
        offer.setExpiresAt(LocalDateTime.now().plusHours(24));
        offer = offerRepository.save(offer);

        notify(offer.getSeller(), "New offer", "A buyer offered a price for " + product.getTitle() + ".", offer);
        return map(offer);
    }

    @Transactional(readOnly = true)
    public Page<ProductOfferResponse> mine(String username, Pageable pageable) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        return offerRepository.findByBuyerId(user.getId(), pageable).map(this::map);
    }

    @Transactional(readOnly = true)
    public Page<ProductOfferResponse> received(String username, Pageable pageable) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        return offerRepository.findBySellerId(user.getId(), pageable).map(this::map);
    }

    @Transactional(noRollbackFor = OfferExpiredException.class)
    public ProductOfferResponse counter(Long offerId, ProductOfferCounterRequest request, String username) {
        validateAmount(request.getAmount());
        ProductOffer offer = offerRepository.findByIdWithLock(offerId)
                .orElseThrow(() -> new AppException(ErrorCode.OFFER_NOT_FOUND));
        expireIfNeeded(offer);
        requireSeller(offer, username);
        if (offer.getStatus() != ProductOfferStatus.PENDING
                && offer.getStatus() != ProductOfferStatus.COUNTERED) {
            throw new AppException(ErrorCode.OFFER_INVALID_STATE);
        }
        if (offer.getCounterCount() >= MAX_COUNTERS) {
            throw new AppException(ErrorCode.OFFER_COUNTER_LIMIT_REACHED);
        }
        offer.setAmount(request.getAmount());
        offer.setCounterCount(offer.getCounterCount() + 1);
        offer.setStatus(ProductOfferStatus.COUNTERED);
        offer.setExpiresAt(LocalDateTime.now().plusHours(24));
        offer = offerRepository.save(offer);
        notify(offer.getBuyer(), "Offer counter", "The seller sent a counter-offer.", offer);
        return map(offer);
    }

    @Transactional(noRollbackFor = OfferExpiredException.class)
    public ProductOfferResponse accept(Long offerId, String username) {
        ProductOffer offer = offerRepository.findByIdWithLock(offerId)
                .orElseThrow(() -> new AppException(ErrorCode.OFFER_NOT_FOUND));
        expireIfNeeded(offer);

        if (offer.getStatus() == ProductOfferStatus.ACCEPTED) {
            requireParticipant(offer, username);
            return map(offer);
        }
        if (offer.getStatus() != ProductOfferStatus.PENDING
                && offer.getStatus() != ProductOfferStatus.COUNTERED) {
            throw new AppException(ErrorCode.OFFER_INVALID_STATE);
        }

        if (offer.getStatus() == ProductOfferStatus.PENDING) {
            requireSeller(offer, username);
        } else {
            requireBuyer(offer, username);
        }

        Product product = productRepository.findByIdWithLock(offer.getProduct().getId())
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));
        if (product.getStatus() != ProductStatus.ACTIVE
                || product.getListingType() == ListingType.RENT) {
            throw new AppException(ErrorCode.OFFER_NOT_ALLOWED);
        }

        Set<OrderStatus> activeStatuses = Set.of(
                OrderStatus.PENDING_SELLER,
                OrderStatus.AWAITING_DEPOSIT,
                OrderStatus.READY_FOR_PICKUP,
                OrderStatus.RENTING,
                OrderStatus.AWAITING_RETURN_DEPOSIT,
                OrderStatus.READY_FOR_RETURN_PICKUP
        );
        if (orderRepository.hasProductReservation(product.getId(), activeStatuses)) {
            throw new AppException(ErrorCode.ACTIVE_ORDER_EXISTS);
        }

        var feeCalc = systemSettingService.calculateFees(
                OrderType.PURCHASE, offer.getAmount(), null, null, null);
        User notificationRecipient = offer.getStatus() == ProductOfferStatus.PENDING
                ? offer.getBuyer()
                : offer.getSeller();
        Order order = new Order();
        order.setOrderNumber("ORD-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
        order.setProduct(product);
        order.setBuyer(offer.getBuyer());
        order.setSeller(offer.getSeller());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order.setOrderType(OrderType.PURCHASE);
        order.setPriceSnapshot(offer.getAmount());
        order.setDepositAmount(BigDecimal.ZERO);
        order.setPlatformFee(feeCalc.platformFee());
        order.setSellerPayout(feeCalc.sellerPayout());
        order.setPaymentStatus(PaymentStatus.UNPAID);
        order = orderRepository.save(order);

        offer.setStatus(ProductOfferStatus.ACCEPTED);
        offer.setAcceptedOrder(order);
        offer = offerRepository.save(offer);
        notify(notificationRecipient, "Offer accepted", "The offer was accepted. A draft order is waiting for seller confirmation.", offer);
        return map(offer);
    }

    @Transactional(noRollbackFor = OfferExpiredException.class)
    public ProductOfferResponse reject(Long offerId, String username) {
        ProductOffer offer = offerRepository.findByIdWithLock(offerId)
                .orElseThrow(() -> new AppException(ErrorCode.OFFER_NOT_FOUND));
        expireIfNeeded(offer);
        requireSeller(offer, username);
        if (offer.getStatus() != ProductOfferStatus.PENDING
                && offer.getStatus() != ProductOfferStatus.COUNTERED) {
            throw new AppException(ErrorCode.OFFER_INVALID_STATE);
        }
        offer.setStatus(ProductOfferStatus.REJECTED);
        offer = offerRepository.save(offer);
        notify(offer.getBuyer(), "Offer rejected", "The seller rejected the offer.", offer);
        return map(offer);
    }

    @Transactional(noRollbackFor = OfferExpiredException.class)
    public ProductOfferResponse cancel(Long offerId, String username) {
        ProductOffer offer = offerRepository.findByIdWithLock(offerId)
                .orElseThrow(() -> new AppException(ErrorCode.OFFER_NOT_FOUND));
        expireIfNeeded(offer);
        requireBuyer(offer, username);
        if (offer.getStatus() != ProductOfferStatus.PENDING
                && offer.getStatus() != ProductOfferStatus.COUNTERED) {
            throw new AppException(ErrorCode.OFFER_INVALID_STATE);
        }
        offer.setStatus(ProductOfferStatus.CANCELLED);
        offer = offerRepository.save(offer);
        return map(offer);
    }

    private void expireIfNeeded(ProductOffer offer) {
        if (!offer.getExpiresAt().isAfter(LocalDateTime.now())
                && (offer.getStatus() == ProductOfferStatus.PENDING
                || offer.getStatus() == ProductOfferStatus.COUNTERED)) {
            offer.setStatus(ProductOfferStatus.EXPIRED);
            offerRepository.save(offer);
            throw new OfferExpiredException();
        }
    }

    private void requireParticipant(ProductOffer offer, String username) {
        if (!offer.getBuyer().getUsername().equals(username)
                && !offer.getSeller().getUsername().equals(username)) {
            throw new AppException(ErrorCode.OFFER_UNAUTHORIZED);
        }
    }

    private void requireSeller(ProductOffer offer, String username) {
        if (!offer.getSeller().getUsername().equals(username)) {
            throw new AppException(ErrorCode.OFFER_UNAUTHORIZED);
        }
    }

    private void requireBuyer(ProductOffer offer, String username) {
        if (!offer.getBuyer().getUsername().equals(username)) {
            throw new AppException(ErrorCode.OFFER_UNAUTHORIZED);
        }
    }

    private void validateAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0
                || amount.compareTo(MAX_AMOUNT) > 0) {
            throw new AppException(ErrorCode.OFFER_INVALID_AMOUNT);
        }
    }

    private void notify(User recipient, String title, String message, ProductOffer offer) {
        notificationService.createBestEffortNotification(
                recipient, title, message, "OFFER", "OFFER", offer.getId());
    }

    private ProductOfferResponse map(ProductOffer offer) {
        ProductOfferResponse response = new ProductOfferResponse();
        response.setId(offer.getId());
        response.setProductId(offer.getProduct().getId());
        response.setProductTitle(offer.getProduct().getTitle());
        response.setBuyerId(offer.getBuyer().getId());
        response.setBuyerUsername(offer.getBuyer().getUsername());
        response.setSellerId(offer.getSeller().getId());
        response.setSellerUsername(offer.getSeller().getUsername());
        response.setAmount(offer.getAmount());
        response.setStatus(offer.getStatus());
        response.setCounterCount(offer.getCounterCount());
        response.setExpiresAt(offer.getExpiresAt());
        response.setAcceptedOrderId(offer.getAcceptedOrder() != null ? offer.getAcceptedOrder().getId() : null);
        response.setCreatedAt(offer.getCreatedAt());
        response.setUpdatedAt(offer.getUpdatedAt());
        return response;
    }

    private static final class OfferExpiredException extends AppException {
        private OfferExpiredException() {
            super(ErrorCode.OFFER_EXPIRED);
        }
    }
}
