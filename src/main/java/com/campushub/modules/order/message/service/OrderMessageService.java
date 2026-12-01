package com.campushub.modules.order.message.service;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.infrastructure.redis.RedisResilientService;
import com.campushub.modules.notification.service.NotificationService;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.message.dto.CreateOrderMessageRequest;
import com.campushub.modules.order.message.dto.OrderMessageResponse;
import com.campushub.modules.order.message.entity.OrderMessage;
import com.campushub.modules.order.message.repository.OrderMessageRepository;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class OrderMessageService {
    private static final Logger log = LoggerFactory.getLogger(OrderMessageService.class);
    private static final Set<OrderStatus> SENDABLE_STATUSES = EnumSet.of(OrderStatus.PENDING_SELLER,
            OrderStatus.AWAITING_DEPOSIT, OrderStatus.READY_FOR_PICKUP, OrderStatus.RENTING,
            OrderStatus.AWAITING_RETURN_DEPOSIT, OrderStatus.READY_FOR_RETURN_PICKUP);
    private static final Pattern URL = Pattern.compile("(?iu)(?:https?://|www\\.)\\S+|(?<![\\p{L}\\p{N}-])(?:[\\p{L}\\p{N}-]+\\.)+(?:com|net|org|edu|gov|io|app|dev|vn|co\\.uk)(?![\\p{L}\\p{N}-])");
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(?:\\+?84|0)(?:[ .-]?\\d){9,10}(?!\\d)");
    private static final Pattern CITIZEN_ID = Pattern.compile("(?<![\\p{L}\\p{N}])(?:\\d[ .-]?){11}\\d(?![\\p{L}\\p{N}])");
    private static final Pattern PICKUP_PIN = Pattern.compile("(?<![\\p{L}\\p{N}])\\d{6}(?![\\p{L}\\p{N}])");

    private final OrderRepository orderRepository;
    private final OrderMessageRepository messageRepository;
    private final UserRepository userRepository;
    private final RedisResilientService redisService;
    private final NotificationService notificationService;

    public OrderMessageService(OrderRepository orderRepository, OrderMessageRepository messageRepository,
                               UserRepository userRepository, RedisResilientService redisService,
                               NotificationService notificationService) {
        this.orderRepository = orderRepository;
        this.messageRepository = messageRepository;
        this.userRepository = userRepository;
        this.redisService = redisService;
        this.notificationService = notificationService;
    }

    @Transactional(readOnly = true)
    public List<OrderMessageResponse> list(Long orderId, Long beforeId, int size, String username) {
        User user = currentNonAdmin(username);
        requireParticipant(order(orderId), user);
        List<OrderMessage> messages = beforeId == null
                ? messageRepository.findByOrderIdAndVisibleTrueOrderByIdDesc(orderId, PageRequest.of(0, size))
                : messageRepository.findByOrderIdAndVisibleTrueAndIdLessThanOrderByIdDesc(orderId, beforeId, PageRequest.of(0, size));
        Collections.reverse(messages);
        return messages.stream().map(message -> response(message, user)).toList();
    }

    @Transactional
    public OrderMessageResponse send(Long orderId, CreateOrderMessageRequest request, String username) {
        User sender = currentActiveNonAdmin(username);
        Order order = order(orderId);
        requireParticipant(order, sender);
        String body = normalizeAndValidate(request.body());

        var existing = messageRepository.findByOrderIdAndSenderIdAndClientMessageId(orderId, sender.getId(), request.clientMessageId());
        if (existing.isPresent()) {
            if (!existing.get().getBody().equals(body)) throw new AppException(ErrorCode.ORDER_MESSAGE_IDEMPOTENCY_CONFLICT);
            return response(existing.get(), sender);
        }
        if (!SENDABLE_STATUSES.contains(order.getStatus())) throw new AppException(ErrorCode.ORDER_MESSAGE_SENDING_NOT_ALLOWED);
        checkRateLimit(orderId, sender.getId());

        OrderMessage message = new OrderMessage();
        message.setOrder(order);
        message.setSender(sender);
        message.setBody(body);
        message.setClientMessageId(request.clientMessageId());
        message = messageRepository.save(message);

        User recipient = order.getBuyer().getId().equals(sender.getId()) ? order.getSeller() : order.getBuyer();
        try {
            notificationService.createBestEffortNotification(recipient, "New order message",
                    "You have a new message about an order.", "ORDER_MESSAGE", "ORDER", order.getId());
        } catch (RuntimeException exception) {
            // The persisted message is the source of truth; notification is only a delivery hint.
            log.warn("Order message notification was not delivered for order #{} ({})", order.getId(),
                    exception.getClass().getSimpleName());
        }
        return response(message, sender);
    }

    @Transactional
    public void markRead(Long orderId, Long throughMessageId, String username) {
        User reader = currentNonAdmin(username);
        Order order = order(orderId);
        requireParticipant(order, reader);
        OrderMessage through = messageRepository.findByIdAndOrderIdAndVisibleTrue(throughMessageId, orderId)
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_MESSAGE_INVALID_READ_BOUNDARY));
        if (through.getSender().getId().equals(reader.getId())) {
            throw new AppException(ErrorCode.ORDER_MESSAGE_INVALID_READ_BOUNDARY);
        }
        messageRepository.markReadThrough(orderId, reader.getId(), throughMessageId);
    }

    private User currentActiveNonAdmin(String username) {
        User user = currentNonAdmin(username);
        if (user.getStatus() == UserStatus.LOCKED) throw new AppException(ErrorCode.USER_LOCKED);
        if (user.getStatus() != UserStatus.ACTIVE) throw new AppException(ErrorCode.USER_PENDING);
        return user;
    }

    private User currentNonAdmin(String username) {
        User user = userRepository.findByUsername(username).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (user.getRole() == Role.ADMIN) throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
        return user;
    }

    private Order order(Long id) {
        return orderRepository.findById(id).orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
    }

    private void requireParticipant(Order order, User user) {
        if (!order.getBuyer().getId().equals(user.getId()) && !order.getSeller().getId().equals(user.getId())) {
            throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
        }
    }

    private String normalizeAndValidate(String candidate) {
        String body = candidate == null ? "" : candidate.strip();
        if (body.isEmpty() || body.codePointCount(0, body.length()) > 1000 || containsDisallowedControl(body)
                || URL.matcher(body).find() || PHONE.matcher(body).find() || CITIZEN_ID.matcher(body).find()
                || PICKUP_PIN.matcher(body).find()) {
            throw new AppException(ErrorCode.ORDER_MESSAGE_CONTENT_REJECTED);
        }
        return body;
    }

    private boolean containsDisallowedControl(String body) {
        return body.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t');
    }

    private void checkRateLimit(Long orderId, Long senderId) {
        String prefix = "order-message:rate:" + senderId + ":" + orderId + ":";
        long minute = redisService.increment(prefix + "minute", Duration.ofMinutes(1));
        long hour = redisService.increment(prefix + "hour", Duration.ofHours(1));
        if (minute > 10 || hour > 30) throw new AppException(ErrorCode.RATE_LIMIT_EXCEEDED);
    }

    private OrderMessageResponse response(OrderMessage message, User viewer) {
        return new OrderMessageResponse(message.getId(), message.getBody(), message.getClientMessageId(),
                message.getSender().getId().equals(viewer.getId()), message.getCreatedAt(), message.getReadAt());
    }
}
