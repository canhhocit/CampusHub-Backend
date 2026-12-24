package com.campushub.modules.locker.service;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.common.security.AesEncryptionService;
import com.campushub.infrastructure.mqtt.LockerMqttGateway;
import com.campushub.infrastructure.redis.RedisResilientService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import com.campushub.modules.audit.entity.AuditAction;
import com.campushub.modules.audit.entity.AuditEntityType;
import com.campushub.modules.audit.service.AuditService;
import com.campushub.modules.locker.dto.KioskActionResponse;
import com.campushub.modules.locker.dto.KioskDepositRequest;
import com.campushub.modules.locker.dto.KioskDeviceCommandResponse;
import com.campushub.modules.locker.dto.KioskPickupRequest;
import com.campushub.modules.locker.dto.KioskSessionConfirmRequest;
import com.campushub.modules.locker.dto.KioskSessionStatusResponse;
import com.campushub.modules.locker.entity.Compartment;
import com.campushub.modules.locker.entity.CompartmentStatus;
import com.campushub.modules.locker.entity.Locker;
import com.campushub.modules.locker.entity.LockerStatus;
import com.campushub.modules.locker.repository.CompartmentRepository;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.marketplace.entity.Product;
import com.campushub.modules.marketplace.entity.ProductStatus;
import com.campushub.modules.marketplace.repository.ProductRepository;
import com.campushub.modules.notification.service.NotificationService;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.entity.OrderType;
import com.campushub.modules.order.entity.PaymentStatus;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.order.service.MockLockerService;
import com.campushub.modules.wallet.service.WalletService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class KioskService {

    private static final Logger log = LoggerFactory.getLogger(KioskService.class);
    private static final String SESSION_KEY_PREFIX = "kiosk:session:";
    private static final String DEVICE_CMD_KEY_PREFIX = "kiosk:device:cmd:";
    private static final String SESSION_RESULT_KEY_PREFIX = "kiosk:session:result:";
    private static final Duration SESSION_TTL = Duration.ofMinutes(2);

    private final LockerRepository lockerRepository;
    private final CompartmentRepository compartmentRepository;
    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final MockLockerService mockLockerService;
    private final PasswordEncoder passwordEncoder;
    private final AesEncryptionService aesEncryptionService;
    private final WalletService walletService;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final KioskRateLimitService kioskRateLimitService;
    private final RedisResilientService redisResilientService;
    private final SecureRandom secureRandom = new SecureRandom();
    private LockerTelemetryService lockerTelemetryService;
    private LockerMqttGateway lockerMqttGateway;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @PersistenceContext
    private EntityManager entityManager;

    @Value("${app.order.require-payment-for-fulfillment:true}")
    private boolean requirePaymentForFulfillment = true;

    public KioskService(LockerRepository lockerRepository,
                        CompartmentRepository compartmentRepository,
                        OrderRepository orderRepository,
                        ProductRepository productRepository,
                        MockLockerService mockLockerService,
                        PasswordEncoder passwordEncoder,
                        AesEncryptionService aesEncryptionService,
                        WalletService walletService,
                        NotificationService notificationService,
                        AuditService auditService,
                        KioskRateLimitService kioskRateLimitService,
                        RedisResilientService redisResilientService) {
        this.lockerRepository = lockerRepository;
        this.compartmentRepository = compartmentRepository;
        this.orderRepository = orderRepository;
        this.productRepository = productRepository;
        this.mockLockerService = mockLockerService;
        this.passwordEncoder = passwordEncoder;
        this.aesEncryptionService = aesEncryptionService;
        this.walletService = walletService;
        this.notificationService = notificationService;
        this.auditService = auditService;
        this.kioskRateLimitService = kioskRateLimitService;
        this.redisResilientService = redisResilientService;
    }

    @Autowired(required = false)
    public void setLockerTelemetryService(LockerTelemetryService lockerTelemetryService) {
        this.lockerTelemetryService = lockerTelemetryService;
    }

    @Autowired(required = false)
    public void setLockerMqttGateway(LockerMqttGateway lockerMqttGateway) {
        this.lockerMqttGateway = lockerMqttGateway;
    }

    private record PickupMatch(Order order, Compartment compartment, boolean isReturnPickup) {}
    private record DepositMatch(Order order, Compartment compartment, boolean isReturnDeposit) {}
    private record KioskSessionData(Long lockerId, Long orderId, String actionType, Long compartmentId) {}

    // =========================================================================
    // 1-STEP LEGACY / DIRECT API (Backwards Compatible)
    // =========================================================================

    @Transactional
    public KioskActionResponse processPickupByPin(Long lockerId, KioskPickupRequest request) {
        return processPickupByPin(lockerId, request, null);
    }

    @Transactional
    public KioskActionResponse processPickupByPin(Long lockerId, KioskPickupRequest request, String clientIp) {
        Locker locker = getLockerOrThrow(lockerId);
        PickupMatch match = validatePickupPin(lockerId, request.getPinCode(), clientIp);

        if (!mockLockerService.openForPickup(locker, match.compartment())) {
            throw new AppException(ErrorCode.MOCK_IOT_DEVICE_ERROR);
        }
        return finalizePickup(locker, match.order(), match.compartment(), match.isReturnPickup());
    }

    @Transactional
    public KioskActionResponse processDepositByOrderNumber(Long lockerId, KioskDepositRequest request) {
        return processDepositByOrderNumber(lockerId, request, null);
    }

    @Transactional
    public KioskActionResponse processDepositByOrderNumber(Long lockerId, KioskDepositRequest request, String clientIp) {
        Locker locker = getLockerOrThrow(lockerId);
        DepositMatch match = validateDepositOrder(lockerId, request.getOrderNumber(), clientIp);

        if (!mockLockerService.openForDeposit(locker, match.compartment())) {
            throw new AppException(ErrorCode.MOCK_IOT_DEVICE_ERROR);
        }
        return finalizeDeposit(locker, match.order(), match.compartment(), match.isReturnDeposit());
    }

    // =========================================================================
    // 2-PHASE REALISTIC HARDWARE SESSION API (Open -> Sensor & Close / Reopen)
    // =========================================================================

    @Transactional
    public KioskActionResponse openPickupSession(Long lockerId, KioskPickupRequest request, String clientIp) {
        Locker locker = getLockerOrThrow(lockerId);
        PickupMatch match = validatePickupPin(lockerId, request.getPinCode(), clientIp);

        if (!mockLockerService.openForPickup(locker, match.compartment())) {
            throw new AppException(ErrorCode.MOCK_IOT_DEVICE_ERROR);
        }

        String actionType = match.isReturnPickup() ? "RETURN_PICKUP" : "BUYER_PICKUP";
        String token = createSession(lockerId, match.order().getId(), actionType, match.compartment().getId());
        enqueueDeviceCommand(lockerId, "OPEN_COMPARTMENT", match.compartment(), match.order(), actionType, token);

        KioskActionResponse response = buildBaseResponse(locker, match.order(), match.compartment(), actionType);
        response.setDoorState("OPEN");
        response.setSessionToken(token);
        response.setSensorItemDetected(true);
        response.setMessage(String.format(
                "Đã mở chốt ngăn %s. Vui lòng lấy sản phẩm '%s' ra khỏi ngăn và đóng cửa tủ để hoàn tất.",
                match.compartment().getCode(),
                match.order().getProduct() != null ? match.order().getProduct().getTitle() : match.order().getOrderNumber()
        ));
        return response;
    }

    @Transactional
    public KioskActionResponse openDepositSession(Long lockerId, KioskDepositRequest request, String clientIp) {
        Locker locker = getLockerOrThrow(lockerId);
        DepositMatch match = validateDepositOrder(lockerId, request.getOrderNumber(), clientIp);

        if (!mockLockerService.openForDeposit(locker, match.compartment())) {
            throw new AppException(ErrorCode.MOCK_IOT_DEVICE_ERROR);
        }

        String actionType = match.isReturnDeposit() ? "RETURN_DEPOSIT" : "SELLER_DEPOSIT";
        String token = createSession(lockerId, match.order().getId(), actionType, match.compartment().getId());
        enqueueDeviceCommand(lockerId, "OPEN_COMPARTMENT", match.compartment(), match.order(), actionType, token);

        KioskActionResponse response = buildBaseResponse(locker, match.order(), match.compartment(), actionType);
        response.setDoorState("OPEN");
        response.setSessionToken(token);
        response.setSensorItemDetected(false);
        response.setMessage(String.format(
                "Đã mở chốt ngăn %s. Vui lòng đặt sản phẩm '%s' vào bên trong và đóng chặt cửa tủ.",
                match.compartment().getCode(),
                match.order().getProduct() != null ? match.order().getProduct().getTitle() : match.order().getOrderNumber()
        ));
        return response;
    }

    @Transactional
    public KioskActionResponse confirmSession(Long lockerId, String sessionToken, KioskSessionConfirmRequest request) {
        KioskSessionData session = getSessionOrThrow(lockerId, sessionToken);
        Locker locker = getLockerOrThrow(lockerId);
        Order order = orderRepository.findByIdWithLock(session.orderId())
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        entityManager.refresh(order, LockModeType.PESSIMISTIC_WRITE);
        getSessionOrThrow(lockerId, sessionToken);
        Compartment compartment = lockAndValidateAction(lockerId, order, session.compartmentId(), session.actionType());

        boolean isDeposit = "SELLER_DEPOSIT".equals(session.actionType()) || "RETURN_DEPOSIT".equals(session.actionType());
        boolean sensorDetected = request != null && request.getSensorItemDetected() != null
                ? request.getSensorItemDetected()
                : isDeposit;

        if (isDeposit && !sensorDetected) {
            throw new AppException(
                    ErrorCode.KIOSK_SENSOR_CHECK_FAILED,
                    "Cảm biến ngăn tủ chưa phát hiện vật phẩm bên trong. Vui lòng mở lại ngăn để đặt hàng hoặc hủy phiên."
            );
        }
        if (!isDeposit && sensorDetected) {
            throw new AppException(
                    ErrorCode.KIOSK_SENSOR_CHECK_FAILED,
                    "Cảm biến phát hiện vẫn còn vật phẩm trong ngăn tủ. Vui lòng mở lại ngăn và lấy hết đồ trước khi đóng cửa."
            );
        }

        KioskActionResponse response;
        if (isDeposit) {
            boolean isReturnDeposit = "RETURN_DEPOSIT".equals(session.actionType());
            if (request != null && request.getWeightKg() != null) {
                if (isReturnDeposit) {
                    order.setReturnWeightKg(request.getWeightKg());
                    if (lockerTelemetryService != null) {
                        lockerTelemetryService.evaluateWeightAnomaly(
                                order, locker, compartment, order.getDepositWeightKg(), request.getWeightKg(), "RETURN_DEPOSIT");
                    }
                } else {
                    order.setDepositWeightKg(request.getWeightKg());
                }
                orderRepository.save(order);
            }
            response = finalizeDeposit(locker, order, compartment, isReturnDeposit);
        } else {
            boolean isReturnPickup = "RETURN_PICKUP".equals(session.actionType());
            if (request != null && request.getInitialWeightKg() != null) {
                order.setPickupWeightKg(request.getInitialWeightKg());
                if (!isReturnPickup && lockerTelemetryService != null) {
                    lockerTelemetryService.evaluateWeightAnomaly(
                            order, locker, compartment, order.getDepositWeightKg(), request.getInitialWeightKg(), "BUYER_PICKUP");
                }
                orderRepository.save(order);
            }
            response = finalizePickup(locker, order, compartment, isReturnPickup);
        }

        response.setSensorItemDetected(sensorDetected);
        saveSessionResult(sessionToken, "COMPLETED", response);
        deleteSession(sessionToken);
        return response;
    }

    @Transactional
    public KioskActionResponse reopenSession(Long lockerId, String sessionToken) {
        KioskSessionData session = getSessionOrThrow(lockerId, sessionToken);
        Locker locker = getLockerOrThrow(lockerId);
        Order order = orderRepository.findByIdWithLock(session.orderId())
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        entityManager.refresh(order, LockModeType.PESSIMISTIC_WRITE);
        getSessionOrThrow(lockerId, sessionToken);
        Compartment compartment = lockAndValidateAction(lockerId, order, session.compartmentId(), session.actionType());

        boolean isDeposit = "SELLER_DEPOSIT".equals(session.actionType()) || "RETURN_DEPOSIT".equals(session.actionType());
        boolean opened = isDeposit
                ? mockLockerService.openForDeposit(locker, compartment)
                : mockLockerService.openForPickup(locker, compartment);
        if (!opened) {
            throw new AppException(ErrorCode.MOCK_IOT_DEVICE_ERROR);
        }

        // Refresh session TTL
        saveSession(sessionToken, session);
        enqueueDeviceCommand(lockerId, "OPEN_COMPARTMENT", compartment, order, session.actionType(), sessionToken);

        KioskActionResponse response = buildBaseResponse(locker, order, compartment, session.actionType());
        response.setDoorState("OPEN");
        response.setSessionToken(sessionToken);
        response.setMessage(String.format("Đã kích hoạt mở lại chốt ngăn %s (Mô phỏng). Vui lòng kiểm tra ngăn tủ rồi đóng cửa.", compartment.getCode()));
        return response;
    }

    @Transactional
    public KioskActionResponse cancelSession(Long lockerId, String sessionToken) {
        KioskSessionData session = getSessionOrThrow(lockerId, sessionToken);
        Locker locker = getLockerOrThrow(lockerId);
        Order order = orderRepository.findByIdWithLock(session.orderId()).orElse(null);
        getSessionOrThrow(lockerId, sessionToken);
        Compartment compartment = compartmentRepository.findById(session.compartmentId()).orElse(null);

        deleteSession(sessionToken);
        log.info("Kiosk session cancelled at locker #{} for order #{}", lockerId, session.orderId());

        KioskActionResponse response = new KioskActionResponse();
        response.setSuccess(true);
        response.setActionType("SESSION_CANCELLED");
        response.setLockerId(locker.getId());
        response.setLockerCode(locker.getCode());
        response.setLockerName(locker.getName());
        if (compartment != null) {
            response.setCompartmentId(compartment.getId());
            response.setCompartmentCode(compartment.getCode());
        }
        if (order != null) {
            response.setOrderId(order.getId());
            response.setOrderNumber(order.getOrderNumber());
            response.setOrderStatus(order.getStatus().name());
        }
        response.setDoorState("CLOSED");
        response.setMessage("Đã hủy phiên thao tác tủ an toàn. Trạng thái đơn hàng được giữ nguyên.");
        response.setTimestamp(Instant.now().toString());
        saveSessionResult(sessionToken, "CANCELLED", response);
        if (compartment != null && order != null) {
            enqueueDeviceCommand(lockerId, "CANCEL_SESSION", compartment, order, session.actionType(), sessionToken);
        }
        return response;
    }

    // =========================================================================
    // INTERNAL VALIDATION & COMPLETION HELPERS
    // =========================================================================

    private Locker getLockerOrThrow(Long lockerId) {
        return lockerRepository.findById(lockerId)
                .orElseThrow(() -> new AppException(ErrorCode.LOCKER_NOT_FOUND));
    }

    private PickupMatch validatePickupPin(Long lockerId, String pinCode, String clientIp) {
        kioskRateLimitService.checkRateLimit(lockerId, clientIp);

        List<Order> candidateOrders = orderRepository.findByLockerIdAndStatusIn(
                lockerId,
                List.of(OrderStatus.READY_FOR_PICKUP, OrderStatus.READY_FOR_RETURN_PICKUP)
        );

        Order matchedOrder = null;
        boolean isReturnPickup = false;

        for (Order o : candidateOrders) {
            if (o.getStatus() == OrderStatus.READY_FOR_PICKUP
                    && o.getLocker() != null
                    && o.getLocker().getId().equals(lockerId)
                    && o.getPickupCodeHash() != null
                    && passwordEncoder.matches(pinCode, o.getPickupCodeHash())) {
                matchedOrder = o;
                isReturnPickup = false;
                break;
            }
            if (o.getStatus() == OrderStatus.READY_FOR_RETURN_PICKUP
                    && o.getReturnCompartment() != null
                    && o.getReturnCompartment().getLocker() != null
                    && o.getReturnCompartment().getLocker().getId().equals(lockerId)
                    && o.getReturnPickupCodeHash() != null
                    && passwordEncoder.matches(pinCode, o.getReturnPickupCodeHash())) {
                matchedOrder = o;
                isReturnPickup = true;
                break;
            }
        }

        if (matchedOrder == null) {
            kioskRateLimitService.recordFailedAttempt(lockerId, clientIp);
            log.warn("Kiosk PIN validation failed at locker #{}", lockerId);
            auditService.log(AuditAction.ORDER_PICKUP_FAILED, AuditEntityType.LOCKER, lockerId,
                    "Kiosk PIN validation failed", false, ErrorCode.INVALID_PICKUP_CODE.name());
            throw new AppException(ErrorCode.INVALID_PICKUP_CODE, "Mã PIN không đúng hoặc đơn hàng không thuộc tủ này");
        }

        // Candidate scanning is not authoritative: reload under the order lock before acting.
        entityManager.refresh(matchedOrder, LockModeType.PESSIMISTIC_WRITE);
        String currentHash = isReturnPickup ? matchedOrder.getReturnPickupCodeHash() : matchedOrder.getPickupCodeHash();
        if (currentHash == null || !passwordEncoder.matches(pinCode, currentHash)) {
            throw new AppException(ErrorCode.INVALID_PICKUP_CODE);
        }

        Compartment compartment = isReturnPickup ? matchedOrder.getReturnCompartment() : matchedOrder.getCompartment();
        if (compartment == null) {
            throw new AppException(ErrorCode.COMPARTMENT_NOT_FOUND);
        }

        compartment = lockAndValidateAction(lockerId, matchedOrder, compartment.getId(),
                isReturnPickup ? "RETURN_PICKUP" : "BUYER_PICKUP");
        kioskRateLimitService.resetFailedAttempts(lockerId, clientIp);

        return new PickupMatch(matchedOrder, compartment, isReturnPickup);
    }

    private DepositMatch validateDepositOrder(Long lockerId, String rawOrderNumber, String clientIp) {
        kioskRateLimitService.checkRateLimit(lockerId, clientIp);

        String orderNum = rawOrderNumber.trim();
        Order order = orderRepository.findByOrderNumber(orderNum).orElse(null);

        if (order == null && orderNum.matches("^\\d{4,13}$")) {
            List<Order> pendingDeposits = orderRepository.findByLockerIdAndStatusIn(
                    lockerId,
                    List.of(OrderStatus.AWAITING_DEPOSIT, OrderStatus.AWAITING_RETURN_DEPOSIT)
            );
            List<Order> suffixMatches = pendingDeposits.stream()
                    .filter(o -> o.getOrderNumber() != null && o.getOrderNumber().contains(orderNum))
                    .toList();
            if (suffixMatches.size() == 1) {
                order = suffixMatches.get(0);
            } else if (suffixMatches.size() > 1) {
                throw new AppException(ErrorCode.INVALID_ORDER_STATUS,
                        "Có nhiều hơn 1 đơn hàng khớp với dãy số '" + orderNum + "'. Vui lòng nhập thêm chữ số hoặc thao tác trên Webapp.");
            }
        }

        if (order == null) {
            kioskRateLimitService.recordFailedAttempt(lockerId, clientIp);
            throw new AppException(ErrorCode.ORDER_NOT_FOUND, "Không tìm thấy đơn hàng với mã: " + orderNum);
        }

        entityManager.refresh(order, LockModeType.PESSIMISTIC_WRITE);

        boolean isReturnDeposit;
        Compartment targetCompartment;
        if (order.getStatus() == OrderStatus.AWAITING_DEPOSIT) {
            isReturnDeposit = false;
            if (order.getLocker() == null || !order.getLocker().getId().equals(lockerId)) {
                kioskRateLimitService.recordFailedAttempt(lockerId, clientIp);
                throw new AppException(ErrorCode.INVALID_ORDER_STATUS, "Đơn hàng này được chỉ định gửi tại trạm tủ khác");
            }
            if (requirePaymentForFulfillment && order.getPaymentStatus() != PaymentStatus.PAID) {
                throw new AppException(ErrorCode.INVALID_PAYMENT_STATUS, "Người mua chưa hoàn tất thanh toán ký quỹ Escrow cho đơn hàng này");
            }
            targetCompartment = order.getCompartment();
        } else if (order.getStatus() == OrderStatus.AWAITING_RETURN_DEPOSIT) {
            isReturnDeposit = true;
            targetCompartment = order.getReturnCompartment();
            if (targetCompartment == null || targetCompartment.getLocker() == null
                    || !targetCompartment.getLocker().getId().equals(lockerId)) {
                kioskRateLimitService.recordFailedAttempt(lockerId, clientIp);
                throw new AppException(ErrorCode.INVALID_ORDER_STATUS, "Đơn trả đồ thuê này được chỉ định tại trạm tủ khác");
            }
        } else {
            throw new AppException(ErrorCode.INVALID_ORDER_STATUS, "Đơn hàng không ở trạng thái chờ gửi hoặc trả đồ vào tủ");
        }

        if (targetCompartment == null) {
            throw new AppException(ErrorCode.NO_AVAILABLE_COMPARTMENT);
        }

        targetCompartment = lockAndValidateAction(lockerId, order, targetCompartment.getId(),
                isReturnDeposit ? "RETURN_DEPOSIT" : "SELLER_DEPOSIT");

        kioskRateLimitService.resetFailedAttempts(lockerId, clientIp);
        return new DepositMatch(order, targetCompartment, isReturnDeposit);
    }

    private Compartment lockAndValidateAction(Long lockerId, Order order, Long compartmentId, String actionType) {
        OrderStatus expectedStatus = switch (actionType) {
            case "SELLER_DEPOSIT" -> OrderStatus.AWAITING_DEPOSIT;
            case "BUYER_PICKUP" -> OrderStatus.READY_FOR_PICKUP;
            case "RETURN_DEPOSIT" -> OrderStatus.AWAITING_RETURN_DEPOSIT;
            case "RETURN_PICKUP" -> OrderStatus.READY_FOR_RETURN_PICKUP;
            default -> throw new AppException(ErrorCode.KIOSK_SESSION_NOT_FOUND);
        };
        if (order.getStatus() != expectedStatus) {
            throw new AppException(ErrorCode.INVALID_ORDER_STATUS);
        }
        boolean isReturn = actionType.startsWith("RETURN_");
        boolean isDeposit = actionType.endsWith("DEPOSIT");
        Compartment assigned = isReturn ? order.getReturnCompartment() : order.getCompartment();
        if ((isReturn && order.getOrderType() != OrderType.RENTAL)
                || assigned == null || !assigned.getId().equals(compartmentId)
                || (!isReturn && (order.getLocker() == null || !order.getLocker().getId().equals(lockerId)))) {
            throw new AppException(ErrorCode.INVALID_COMPARTMENT_STATUS);
        }
        if (requirePaymentForFulfillment && order.getPaymentStatus() != PaymentStatus.PAID) {
            throw new AppException(ErrorCode.INVALID_PAYMENT_STATUS);
        }
        if ("BUYER_PICKUP".equals(actionType) && order.getPickupDeadline() != null
                && !order.getPickupDeadline().isAfter(LocalDateTime.now())) {
            throw new AppException(ErrorCode.PICKUP_CODE_EXPIRED);
        }

        // Match the order -> locker -> compartment lock order used by OrderService.
        Locker locker = lockerRepository.findByIdWithLock(lockerId)
                .orElseThrow(() -> new AppException(ErrorCode.LOCKER_NOT_FOUND));
        entityManager.refresh(locker, LockModeType.PESSIMISTIC_WRITE);
        if (locker.getStatus() != LockerStatus.ACTIVE) {
            throw new AppException(ErrorCode.LOCKER_NOT_ACTIVE);
        }
        Compartment compartment = compartmentRepository.findByIdWithLock(compartmentId)
                .orElseThrow(() -> new AppException(ErrorCode.COMPARTMENT_NOT_FOUND));
        entityManager.refresh(compartment, LockModeType.PESSIMISTIC_WRITE);
        if (!compartment.getLocker().getId().equals(lockerId)
                || compartment.getStatus() != (isDeposit ? CompartmentStatus.RESERVED : CompartmentStatus.OCCUPIED)) {
            throw new AppException(ErrorCode.INVALID_COMPARTMENT_STATUS);
        }
        return compartment;
    }

    private KioskActionResponse finalizePickup(Locker locker, Order matchedOrder, Compartment compartment, boolean isReturnPickup) {
        if (!mockLockerService.confirmItemPickedUp(locker, compartment)) {
            throw new AppException(ErrorCode.MOCK_IOT_DEVICE_ERROR);
        }

        compartment.setStatus(CompartmentStatus.AVAILABLE);
        compartmentRepository.save(compartment);

        String actionType = isReturnPickup ? "RETURN_PICKUP" : "BUYER_PICKUP";
        Product product = matchedOrder.getProduct();

        if (!isReturnPickup) {
            matchedOrder.setPickedUpAt(LocalDateTime.now());
            matchedOrder.setEncryptedPickupCode(null);
            matchedOrder.setPickupCodeHash(null);

            if (matchedOrder.getOrderType() == OrderType.RENTAL) {
                matchedOrder.setStatus(OrderStatus.RENTING);
                int duration = matchedOrder.getRentalDurationDays() != null && matchedOrder.getRentalDurationDays() > 0
                        ? matchedOrder.getRentalDurationDays()
                        : 1;
                matchedOrder.setDueReturnAt(matchedOrder.getPickedUpAt().plusDays(duration));
                if (product != null) product.setStatus(ProductStatus.RENTED);
            } else {
                matchedOrder.setStatus(OrderStatus.COMPLETED);
                if (product != null) product.setStatus(ProductStatus.SOLD);
                walletService.creditOrderPayout(matchedOrder);
            }
            if (product != null) productRepository.save(product);
            orderRepository.save(matchedOrder);

            notificationService.createNotification(
                    matchedOrder.getSeller(),
                    "Người mua đã nhận hàng qua Kiosk Locker",
                    String.format("Người mua đã nhập PIN và nhận hàng '%s' từ tủ %s (ngăn %s).",
                            product != null ? product.getTitle() : matchedOrder.getOrderNumber(),
                            locker.getName(), compartment.getCode()),
                    "ORDER_PICKED_UP",
                    "ORDER",
                    matchedOrder.getId()
            );
        } else {
            matchedOrder.setStatus(OrderStatus.COMPLETED);
            matchedOrder.setReturnPickedUpAt(LocalDateTime.now());
            matchedOrder.beginInspection();
            notificationService.createNotification(matchedOrder.getSeller(), "Kiểm tra đồ vừa nhận",
                    "Xác nhận tình trạng hoặc báo sự cố trong " + matchedOrder.inspectionHours + " giờ. Hết hạn sẽ tự quyết toán nếu không có khiếu nại.",
                    "ORDER_COMPLETED", "ORDER", matchedOrder.getId());
            matchedOrder.setEncryptedReturnPickupCode(null);
            matchedOrder.setReturnPickupCodeHash(null);

            if (product != null) {
                product.setStatus(ProductStatus.ACTIVE);
                productRepository.save(product);
            }


            orderRepository.save(matchedOrder);

            notificationService.createNotification(
                    matchedOrder.getBuyer(),
                    "Đơn thuê hoàn tất",
                    String.format("Người cho thuê đã nhận lại sản phẩm '%s'. Tiền thuê và cọc được giữ trong thời gian kiểm tra hoặc khi có khiếu nại.",
                            product != null ? product.getTitle() : matchedOrder.getOrderNumber()),
                    "ORDER_COMPLETED",
                    "ORDER",
                    matchedOrder.getId()
            );
        }

        KioskActionResponse response = buildBaseResponse(locker, matchedOrder, compartment, actionType);
        response.setDoorState("CLOSED");
        response.setSensorItemDetected(false);
        response.setMessage(isReturnPickup
                ? String.format("Nhận lại đồ thuê thành công tại ngăn %s! Xem trạng thái quyết toán trong ví.", compartment.getCode())
                : String.format("Xác nhận đã lấy hàng tại ngăn %s thành công! Đơn hàng đã được cập nhật và chốt phiên.", compartment.getCode()));

        log.info("Kiosk pickup completed at locker #{} (compartment {}) for order #{}",
                locker.getId(), compartment.getCode(), matchedOrder.getId());
        return response;
    }

    private KioskActionResponse finalizeDeposit(Locker locker, Order order, Compartment compartment, boolean isReturnDeposit) {
        if (!mockLockerService.confirmItemDeposited(locker, compartment)) {
            throw new AppException(ErrorCode.MOCK_IOT_DEVICE_ERROR);
        }

        compartment.setStatus(CompartmentStatus.OCCUPIED);
        compartmentRepository.save(compartment);

        int codeInt = secureRandom.nextInt(1_000_000);
        String rawCode = String.format("%06d", codeInt);
        Product product = order.getProduct();
        String productTitle = product != null ? product.getTitle() : order.getOrderNumber();

        if (!isReturnDeposit) {
            order.setPickupCodeHash(passwordEncoder.encode(rawCode));
            order.setEncryptedPickupCode(aesEncryptionService.encrypt(rawCode));
            order.setPickupDeadline(LocalDateTime.now().plusHours(48));
            order.setDepositAt(LocalDateTime.now());
            order.setPickupAttempts(0);
            order.setStatus(OrderStatus.READY_FOR_PICKUP);
            orderRepository.save(order);

            notificationService.createNotification(
                    order.getBuyer(),
                    "Hàng đã được gửi vào tủ!",
                    String.format("Người bán đã gửi hàng '%s' vào tủ %s (Ngăn %s). Mã PIN lấy đồ: %s",
                            productTitle, locker.getName(), compartment.getCode(), rawCode),
                    "ORDER_DEPOSITED",
                    "ORDER",
                    order.getId()
            );
        } else {
            order.setReturnPickupCodeHash(passwordEncoder.encode(rawCode));
            order.setEncryptedReturnPickupCode(aesEncryptionService.encrypt(rawCode));
            order.setReturnDepositAt(LocalDateTime.now());
            order.setStatus(OrderStatus.READY_FOR_RETURN_PICKUP);
            orderRepository.save(order);

            notificationService.createNotification(
                    order.getSeller(),
                    "Người thuê đã trả đồ vào tủ!",
                    String.format("Người thuê đã trả '%s' vào tủ %s (Ngăn %s). Mã PIN nhận lại đồ: %s",
                            productTitle, locker.getName(), compartment.getCode(), rawCode),
                    "ORDER_RETURN_DEPOSITED",
                    "ORDER",
                    order.getId()
            );
        }

        String actionType = isReturnDeposit ? "RETURN_DEPOSIT" : "SELLER_DEPOSIT";
        KioskActionResponse response = buildBaseResponse(locker, order, compartment, actionType);
        response.setDoorState("CLOSED");
        response.setSensorItemDetected(true);
        response.setMessage(isReturnDeposit
                ? String.format("Xác nhận đã trả đồ thuê vào ngăn %s! Mã PIN nhận lại đồ đã được gửi cho chủ sản phẩm.", compartment.getCode())
                : String.format("Xác nhận đã gửi hàng vào ngăn %s! Mã PIN nhận đồ đã được gửi tự động cho người mua.", compartment.getCode()));

        log.info("Kiosk {} completed at locker #{} (compartment {}) for order #{}",
                actionType, locker.getId(), compartment.getCode(), order.getId());
        return response;
    }

    private KioskActionResponse buildBaseResponse(Locker locker, Order order, Compartment compartment, String actionType) {
        KioskActionResponse response = new KioskActionResponse();
        response.setSuccess(true);
        response.setActionType(actionType);
        response.setOrderId(order.getId());
        response.setOrderNumber(order.getOrderNumber());
        response.setOrderStatus(order.getStatus().name());
        response.setLockerId(locker.getId());
        response.setLockerCode(locker.getCode());
        response.setLockerName(locker.getName());
        response.setCompartmentId(compartment.getId());
        response.setCompartmentCode(compartment.getCode());
        if (order.getProduct() != null) {
            response.setProductTitle(order.getProduct().getTitle());
        }
        response.setTimestamp(Instant.now().toString());
        return response;
    }

    private String createSession(Long lockerId, Long orderId, String actionType, Long compartmentId) {
        String token = UUID.randomUUID().toString();
        saveSession(token, new KioskSessionData(lockerId, orderId, actionType, compartmentId));
        return token;
    }

    private void saveSession(String token, KioskSessionData data) {
        String serialized = data.lockerId() + "|" + data.orderId() + "|" + data.actionType() + "|" + data.compartmentId();
        redisResilientService.set(SESSION_KEY_PREFIX + token, serialized, SESSION_TTL);
    }

    private KioskSessionData getSessionOrThrow(Long lockerId, String token) {
        if (token == null || token.isBlank()) {
            throw new AppException(ErrorCode.KIOSK_SESSION_NOT_FOUND);
        }
        String raw = redisResilientService.get(SESSION_KEY_PREFIX + token);
        if (raw == null || raw.isBlank()) {
            throw new AppException(ErrorCode.KIOSK_SESSION_NOT_FOUND);
        }
        String[] parts = raw.split("\\|", -1);
        if (parts.length != 4) {
            throw new AppException(ErrorCode.KIOSK_SESSION_NOT_FOUND);
        }
        try {
            Long sessionLockerId = Long.parseLong(parts[0]);
            if (!sessionLockerId.equals(lockerId)) {
                throw new AppException(ErrorCode.KIOSK_SESSION_NOT_FOUND, "Phiên thao tác không thuộc trạm tủ này");
            }
            return new KioskSessionData(
                    sessionLockerId,
                    Long.parseLong(parts[1]),
                    parts[2],
                    Long.parseLong(parts[3])
            );
        } catch (NumberFormatException ex) {
            throw new AppException(ErrorCode.KIOSK_SESSION_NOT_FOUND);
        }
    }

    private void deleteSession(String token) {
        redisResilientService.delete(SESSION_KEY_PREFIX + token);
    }

    // =========================================================================
    // HARDWARE DEVICE POLLING & WEBAPP SESSION SYNC
    // =========================================================================

    public KioskDeviceCommandResponse pollDeviceCommand(Long lockerId) {
        getLockerOrThrow(lockerId);
        String key = DEVICE_CMD_KEY_PREFIX + lockerId;
        String raw = redisResilientService.get(key);
        KioskDeviceCommandResponse response = new KioskDeviceCommandResponse();
        response.setLockerId(lockerId);
        response.setTimestamp(Instant.now().toString());

        if (raw == null || raw.isBlank()) {
            response.setHasCommand(false);
            return response;
        }

        redisResilientService.delete(key);
        String[] parts = raw.split("\\|", -1);
        if (parts.length < 8) {
            response.setHasCommand(false);
            return response;
        }

        response.setHasCommand(true);
        response.setCommandId(parts[0]);
        response.setCommandType(parts[1]);
        response.setCompartmentId(parseLongOrNull(parts[2]));
        response.setCompartmentCode(parts[3]);
        response.setActionType(parts[4]);
        response.setSessionToken(parts[5]);
        response.setOrderNumber(parts[6]);
        response.setProductTitle(parts[7]);
        return response;
    }

    public KioskSessionStatusResponse getSessionStatus(Long lockerId, String sessionToken) {
        KioskSessionStatusResponse response = new KioskSessionStatusResponse();
        response.setSessionToken(sessionToken);
        response.setLockerId(lockerId);
        response.setTimestamp(Instant.now().toString());

        if (sessionToken == null || sessionToken.isBlank()) {
            response.setState("EXPIRED");
            return response;
        }

        String activeRaw = redisResilientService.get(SESSION_KEY_PREFIX + sessionToken);
        if (activeRaw != null && !activeRaw.isBlank()) {
            String[] parts = activeRaw.split("\\|", -1);
            if (parts.length == 4 && String.valueOf(lockerId).equals(parts[0])) {
                response.setState("ACTIVE");
                response.setActionType(parts[2]);
                response.setCompartmentId(parseLongOrNull(parts[3]));
                return response;
            }
        }

        String resultRaw = redisResilientService.get(SESSION_RESULT_KEY_PREFIX + sessionToken);
        if (resultRaw != null && !resultRaw.isBlank()) {
            String[] parts = resultRaw.split("\\|", -1);
            if (parts.length >= 10 && String.valueOf(lockerId).equals(parts[2])) {
                response.setState(parts[0]);
                response.setActionType(parts[1]);
                response.setCompartmentId(parseLongOrNull(parts[3]));
                response.setCompartmentCode(parts[4]);
                response.setOrderNumber(parts[5]);
                response.setOrderStatus(parts[6]);
                response.setProductTitle(parts[7]);
                response.setSensorItemDetected("true".equalsIgnoreCase(parts[8]));
                response.setMessage(parts[9]);
                return response;
            }
        }

        response.setState("EXPIRED");
        return response;
    }

    private void enqueueDeviceCommand(Long lockerId, String commandType, Compartment compartment,
                                      Order order, String actionType, String sessionToken) {
        String commandId = UUID.randomUUID().toString();
        String productTitle = (order.getProduct() != null && order.getProduct().getTitle() != null)
                ? sanitizePipe(order.getProduct().getTitle())
                : sanitizePipe(order.getOrderNumber());
        String serialized = String.join("|",
                commandId,
                sanitizePipe(commandType),
                String.valueOf(compartment.getId()),
                sanitizePipe(compartment.getCode()),
                sanitizePipe(actionType),
                sanitizePipe(sessionToken),
                sanitizePipe(order.getOrderNumber()),
                productTitle
        );
        redisResilientService.set(DEVICE_CMD_KEY_PREFIX + lockerId, serialized, SESSION_TTL);
        if (lockerMqttGateway != null && lockerMqttGateway.isConnected()) {
            try {
                java.util.Map<String, Object> cmdPayload = new java.util.LinkedHashMap<>();
                cmdPayload.put("commandId", commandId);
                cmdPayload.put("commandType", commandType);
                cmdPayload.put("compartmentId", compartment.getId());
                cmdPayload.put("compartmentCode", compartment.getCode());
                cmdPayload.put("actionType", actionType);
                cmdPayload.put("sessionToken", sessionToken);
                cmdPayload.put("orderNumber", order.getOrderNumber());
                cmdPayload.put("productTitle", productTitle);
                cmdPayload.put("epochSec", Instant.now().getEpochSecond());
                lockerMqttGateway.publishCommand(lockerId, objectMapper.writeValueAsString(cmdPayload));
            } catch (Exception ex) {
                log.warn("MQTT publishCommand skipped for locker {}: {}", lockerId, ex.getMessage());
            }
        }
    }

    private void saveSessionResult(String sessionToken, String state, KioskActionResponse actionResponse) {
        String serialized = String.join("|",
                sanitizePipe(state),
                sanitizePipe(actionResponse.getActionType()),
                String.valueOf(actionResponse.getLockerId()),
                String.valueOf(actionResponse.getCompartmentId()),
                sanitizePipe(actionResponse.getCompartmentCode()),
                sanitizePipe(actionResponse.getOrderNumber()),
                sanitizePipe(actionResponse.getOrderStatus()),
                sanitizePipe(actionResponse.getProductTitle()),
                String.valueOf(Boolean.TRUE.equals(actionResponse.getSensorItemDetected())),
                sanitizePipe(actionResponse.getMessage())
        );
        redisResilientService.set(SESSION_RESULT_KEY_PREFIX + sessionToken, serialized, SESSION_TTL);
    }

    private String sanitizePipe(String value) {
        return value == null ? "" : value.replace("|", " ").replace("\n", " ").replace("\r", " ");
    }

    private Long parseLongOrNull(String value) {
        if (value == null || value.isBlank() || "null".equals(value)) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
