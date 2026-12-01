package com.campushub.modules.order.message;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.infrastructure.redis.RedisResilientService;
import com.campushub.modules.marketplace.entity.Category;
import com.campushub.modules.marketplace.entity.Product;
import com.campushub.modules.marketplace.entity.ProductStatus;
import com.campushub.modules.marketplace.repository.CategoryRepository;
import com.campushub.modules.marketplace.repository.ProductRepository;
import com.campushub.modules.notification.repository.NotificationRepository;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.message.dto.CreateOrderMessageRequest;
import com.campushub.modules.order.message.repository.OrderMessageRepository;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
class OrderMessageIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository userRepository;
    @Autowired CategoryRepository categoryRepository;
    @Autowired ProductRepository productRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderMessageRepository messageRepository;
    @Autowired NotificationRepository notificationRepository;
    @Autowired RedisResilientService redisService;
    @MockitoSpyBean com.campushub.modules.notification.service.NotificationService notificationService;

    private User buyer;
    private User seller;
    private User outsider;
    private User admin;
    private Order order;

    @BeforeEach
    void setup() {
        redisService.clearMemoryStore();
        messageRepository.deleteAll();
        notificationRepository.deleteAll();
        buyer = user("message-buyer", Role.STUDENT, UserStatus.ACTIVE);
        seller = user("message-seller", Role.STUDENT, UserStatus.ACTIVE);
        outsider = user("message-outsider", Role.STUDENT, UserStatus.ACTIVE);
        admin = user("message-admin", Role.ADMIN, UserStatus.ACTIVE);
        order = order(buyer, seller, OrderStatus.PENDING_SELLER);
    }

    @Test
    void onlyParticipantsCanUseTheApiAndAdminsAreExplicitlyDenied() throws Exception {
        String path = path(order);
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).with(auth(outsider))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED_ACTION"));
        mvc.perform(get(path).with(auth(admin))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED_ACTION"));
    }

    @Test
    void rejectsInvalidMessagePageSizesAsBadRequests() throws Exception {
        mvc.perform(get(path(order)).param("size", "0").with(auth(buyer))).andExpect(status().isBadRequest());
        mvc.perform(get(path(order)).param("size", "51").with(auth(buyer))).andExpect(status().isBadRequest());
        mvc.perform(get(path(order)).param("size", "not-a-number").with(auth(buyer))).andExpect(status().isBadRequest());
    }

    @Test
    void sendIsTextOnlyIdempotentAndNotifiesOnlyTheCounterparty() throws Exception {
        UUID clientId = UUID.randomUUID();
        var first = mvc.perform(post(path(order)).with(auth(buyer)).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new CreateOrderMessageRequest("  Meet\nnear the library  ", clientId))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.body").value("Meet\nnear the library"))
                .andExpect(jsonPath("$.sentByMe").value(true)).andExpect(jsonPath("$.senderEmail").doesNotExist())
                .andExpect(jsonPath("$.senderId").doesNotExist()).andReturn();
        long id = mapper.readTree(first.getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(post(path(order)).with(auth(buyer)).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new CreateOrderMessageRequest("Meet\nnear the library", clientId))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(id));
        mvc.perform(post(path(order)).with(auth(buyer)).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new CreateOrderMessageRequest("different", clientId))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("ORDER_MESSAGE_IDEMPOTENCY_CONFLICT"));
        assertEquals(1, messageRepository.count());
        var notification = notificationRepository.findByUserIdOrderByCreatedAtDesc(seller.getId(), org.springframework.data.domain.PageRequest.of(0, 5)).getContent().get(0);
        assertEquals("ORDER_MESSAGE", notification.getType());
        assertEquals("ORDER", notification.getReferenceType());
        assertEquals(order.getId(), notification.getReferenceId());
        assertEquals("You have a new message about an order.", notification.getMessage());
    }

    @Test
    void notificationFailureDoesNotRollbackThePersistedMessage() throws Exception {
        org.mockito.Mockito.doThrow(new IllegalStateException("notification unavailable"))
                .when(notificationService).createBestEffortNotification(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyLong());

        mvc.perform(post(path(order)).with(auth(buyer)).contentType(MediaType.APPLICATION_JSON).content(request("message persists")))
                .andExpect(status().isCreated());
        assertEquals(1, messageRepository.count());
        assertEquals(0, notificationRepository.count());
    }

    @Test
    void rejectsInactiveSendersTerminalOrdersAndSensitiveOrNonTextContent() throws Exception {
        seller.setStatus(UserStatus.LOCKED);
        userRepository.save(seller);
        mvc.perform(post(path(order)).with(auth(seller)).contentType(MediaType.APPLICATION_JSON).content(request("hello")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("USER_LOCKED"));
        seller.setStatus(UserStatus.PENDING);
        userRepository.save(seller);
        mvc.perform(post(path(order)).with(auth(seller)).contentType(MediaType.APPLICATION_JSON).content(request("hello")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("USER_PENDING"));
        seller.setStatus(UserStatus.ACTIVE);
        userRepository.save(seller);
        order.setStatus(OrderStatus.COMPLETED);
        order = orderRepository.save(order);
        mvc.perform(post(path(order)).with(auth(seller)).contentType(MediaType.APPLICATION_JSON).content(request("hello")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("ORDER_MESSAGE_SENDING_NOT_ALLOWED"));
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.save(order);
        for (String body : new String[]{"https://example.com", "mail me a@b.com", "090 123 4567", "012345678901", "123456", " \t "}) {
            mvc.perform(post(path(order)).with(auth(seller)).contentType(MediaType.APPLICATION_JSON).content(request(body)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("ORDER_MESSAGE_CONTENT_REJECTED"));
        }
    }

    @Test
    void sendingIsLimitedToTheSixExplicitlyActiveOrderStates() throws Exception {
        for (OrderStatus orderStatus : new OrderStatus[]{OrderStatus.PENDING_SELLER, OrderStatus.AWAITING_DEPOSIT,
                OrderStatus.READY_FOR_PICKUP, OrderStatus.RENTING, OrderStatus.AWAITING_RETURN_DEPOSIT,
                OrderStatus.READY_FOR_RETURN_PICKUP}) {
            Order candidate = order(buyer, seller, orderStatus);
            mvc.perform(post(path(candidate)).with(auth(buyer)).contentType(MediaType.APPLICATION_JSON).content(request("allowed")))
                    .andExpect(status().isCreated());
        }
        for (OrderStatus orderStatus : new OrderStatus[]{OrderStatus.COMPLETED, OrderStatus.CANCELLED,
                OrderStatus.REJECTED, OrderStatus.EXPIRED}) {
            Order candidate = order(buyer, seller, orderStatus);
            mvc.perform(post(path(candidate)).with(auth(buyer)).contentType(MediaType.APPLICATION_JSON).content(request("blocked")))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("ORDER_MESSAGE_SENDING_NOT_ALLOWED"));
        }
    }

    @Test
    void paginationIsOrderScopedChronologicalAndReadOnlyTouchesCounterpartyMessages() throws Exception {
        long first = send(buyer, order, "one");
        long second = send(seller, order, "two");
        long third = send(buyer, order, "three");
        Order other = order(buyer, seller, OrderStatus.PENDING_SELLER);
        send(buyer, other, "other");
        mvc.perform(get(path(order)).param("size", "2").with(auth(buyer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(second)).andExpect(jsonPath("$[1].id").value(third));
        mvc.perform(get(path(order)).param("before", String.valueOf(second)).with(auth(buyer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(first));
        mvc.perform(patch(path(order) + "/read").with(auth(buyer)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"throughMessageId\":" + second + "}"))
                .andExpect(status().isNoContent());
        assertNotNull(messageRepository.findById(second).orElseThrow().getReadAt());
        assertFalse(messageRepository.findById(first).orElseThrow().getReadAt() != null);
        mvc.perform(patch(path(order) + "/read").with(auth(buyer)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"throughMessageId\":" + third + "}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("ORDER_MESSAGE_INVALID_READ_BOUNDARY"));
    }

    @Test
    void rateLimitsAtTenMessagesPerMinute() throws Exception {
        for (int i = 0; i < 10; i++) {
            mvc.perform(post(path(order)).with(auth(buyer)).contentType(MediaType.APPLICATION_JSON).content(request("message " + i)))
                    .andExpect(status().isCreated());
        }
        mvc.perform(post(path(order)).with(auth(buyer)).contentType(MediaType.APPLICATION_JSON).content(request("blocked")))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.error").value("RATE_LIMIT_EXCEEDED"));
    }

    private User user(String username, Role role, UserStatus status) {
        User user = new User();
        user.setUsername(username + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10));
        user.setEmail(UUID.randomUUID() + "@test.local");
        user.setPasswordHash("hash");
        user.setFullName(username);
        user.setRole(role);
        user.setStatus(status);
        user.setIdentityVerified(true);
        user.setIdentityReviewedAt(LocalDateTime.now());
        return userRepository.save(user);
    }

    private Order order(User orderBuyer, User orderSeller, OrderStatus status) {
        Category category = new Category();
        category.setName("Message category " + UUID.randomUUID());
        category.setSlug("message-" + UUID.randomUUID());
        category.setActive(true);
        category = categoryRepository.save(category);
        Product product = new Product();
        product.setTitle("Message product");
        product.setCategory(category);
        product.setOwner(orderSeller);
        product.setPrice(BigDecimal.TEN);
        product.setStatus(ProductStatus.ACTIVE);
        product = productRepository.save(product);
        Order result = new Order();
        result.setOrderNumber("MSG-" + UUID.randomUUID());
        result.setProduct(product);
        result.setBuyer(orderBuyer);
        result.setSeller(orderSeller);
        result.setPriceSnapshot(BigDecimal.TEN);
        result.setStatus(status);
        return orderRepository.save(result);
    }

    private long send(User sender, Order target, String body) throws Exception {
        var result = mvc.perform(post(path(target)).with(auth(sender)).contentType(MediaType.APPLICATION_JSON).content(request(body)))
                .andExpect(status().isCreated()).andReturn();
        return mapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }

    private String request(String body) throws Exception {
        return mapper.writeValueAsString(new CreateOrderMessageRequest(body, UUID.randomUUID()));
    }

    private String path(Order target) { return "/api/v1/orders/" + target.getId() + "/messages"; }

    private org.springframework.test.web.servlet.request.RequestPostProcessor auth(User user) {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(user.getUsername())
                .roles(user.getRole().name());
    }
}
