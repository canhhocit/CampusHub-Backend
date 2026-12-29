package com.campushub.modules.order;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.modules.locker.entity.Compartment;
import com.campushub.modules.locker.entity.CompartmentStatus;
import com.campushub.modules.locker.entity.Locker;
import com.campushub.modules.locker.entity.LockerStatus;
import com.campushub.modules.locker.repository.CompartmentRepository;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.marketplace.entity.Category;
import com.campushub.modules.marketplace.entity.Product;
import com.campushub.modules.marketplace.entity.ProductStatus;
import com.campushub.modules.marketplace.repository.CategoryRepository;
import com.campushub.modules.marketplace.repository.ProductRepository;
import com.campushub.modules.order.dto.OrderAcceptRequest;
import com.campushub.modules.order.dto.OrderCreateRequest;
import com.campushub.modules.order.dto.OrderPickupRequest;
import com.campushub.modules.order.dto.OrderRejectRequest;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.order.service.OrderService;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
public class OrderIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private LockerRepository lockerRepository;

    @Autowired
    private CompartmentRepository compartmentRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderService orderService;

    private User seller;
    private User buyer;
    private User otherUser;
    private Category category;
    private Locker locker;
    private Compartment compartment;
    private Product product;

    @BeforeEach
    public void setup() {
        if (!userRepository.existsByUsername("seller_order_test")) {
            seller = new User();
            seller.setUsername("seller_order_test");
            seller.setEmail("seller_order@test.com");
            seller.setPasswordHash("hash");
            seller.setFullName("Seller Test");
            seller.setRole(Role.STUDENT);
            seller.setStatus(UserStatus.ACTIVE);
            seller.setIdentityVerified(true); seller.setIdentityReviewedAt(java.time.LocalDateTime.now());
            seller = userRepository.save(seller);
        } else {
            seller = userRepository.findByUsername("seller_order_test").get();
        }

        if (!userRepository.existsByUsername("buyer_order_test")) {
            buyer = new User();
            buyer.setUsername("buyer_order_test");
            buyer.setEmail("buyer_order@test.com");
            buyer.setPasswordHash("hash");
            buyer.setFullName("Buyer Test");
            buyer.setRole(Role.STUDENT);
            buyer.setStatus(UserStatus.ACTIVE);
            buyer.setIdentityVerified(true); buyer.setIdentityReviewedAt(java.time.LocalDateTime.now());
            buyer = userRepository.save(buyer);
        } else {
            buyer = userRepository.findByUsername("buyer_order_test").get();
        }

        if (!userRepository.existsByUsername("other_order_test")) {
            otherUser = new User();
            otherUser.setUsername("other_order_test");
            otherUser.setEmail("other_order@test.com");
            otherUser.setPasswordHash("hash");
            otherUser.setFullName("Other User");
            otherUser.setRole(Role.STUDENT);
            otherUser.setStatus(UserStatus.ACTIVE);
            otherUser.setIdentityVerified(true); otherUser.setIdentityReviewedAt(java.time.LocalDateTime.now());
            otherUser = userRepository.save(otherUser);
        } else {
            otherUser = userRepository.findByUsername("other_order_test").get();
        }

        List<Category> activeCategories = categoryRepository.findByIsActiveTrueOrderByNameAsc();
        if (!activeCategories.isEmpty()) {
            category = activeCategories.get(0);
        } else {
            category = new Category();
            category.setName("Order Test Category " + System.nanoTime());
            category.setSlug("cat-order-test-" + System.nanoTime());
            category.setActive(true);
            category = categoryRepository.save(category);
        }

        locker = new Locker();
        locker.setCode("LK-ORD-" + System.nanoTime());
        locker.setName("Order Test Locker");
        locker.setLocation("Campus Station");
        locker.setStatus(LockerStatus.ACTIVE);
        locker = lockerRepository.save(locker);

        compartment = new Compartment();
        compartment.setLocker(locker);
        compartment.setCode("CP-01");
        compartment.setStatus(CompartmentStatus.AVAILABLE);
        compartment = compartmentRepository.save(compartment);

        product = new Product();
        product.setTitle("Calculus Textbook");
        product.setDescription("Calculus 1 & 2 Textbook in good condition");
        product.setPrice(new BigDecimal("150000.00"));
        product.setStatus(ProductStatus.ACTIVE);
        product.setCategory(category);
        product.setOwner(seller);
        product = productRepository.save(product);
    }

    @Test
    public void testAnonymousCannotAccessOrders() throws Exception {
        mockMvc.perform(get("/api/v1/orders/buying"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/orders/selling"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(username = "buyer_order_test", roles = "STUDENT")
    public void testBuyerCreateOrderSuccess() throws Exception {
        OrderCreateRequest req = new OrderCreateRequest();
        req.setProductId(product.getId());

        mockMvc.perform(post("/api/v1/orders").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderNumber").isNotEmpty())
                .andExpect(jsonPath("$.status").value("PENDING_SELLER"))
                .andExpect(jsonPath("$.productId").value(product.getId()))
                .andExpect(jsonPath("$.priceSnapshot").value(150000.00))
                .andExpect(jsonPath("$.buyerUsername").value("buyer_order_test"))
                .andExpect(jsonPath("$.sellerUsername").value("seller_order_test"));
    }

    @Test
    @WithMockUser(username = "seller_order_test", roles = "STUDENT")
    public void testCannotOrderOwnProduct() throws Exception {
        OrderCreateRequest req = new OrderCreateRequest();
        req.setProductId(product.getId());

        mockMvc.perform(post("/api/v1/orders").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("CANNOT_ORDER_OWN_PRODUCT"));
    }

    @Test
    @WithMockUser(username = "buyer_order_test", roles = "STUDENT")
    public void testCannotOrderNonActiveProduct() throws Exception {
        product.setStatus(ProductStatus.SOLD);
        productRepository.saveAndFlush(product);

        OrderCreateRequest req = new OrderCreateRequest();
        req.setProductId(product.getId());

        mockMvc.perform(post("/api/v1/orders").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PRODUCT_NOT_AVAILABLE_FOR_ORDER"));
    }

    @Test
    @WithMockUser(username = "buyer_order_test", roles = "STUDENT")
    public void testDuplicateActiveOrderRejected() throws Exception {
        OrderCreateRequest req = new OrderCreateRequest();
        req.setProductId(product.getId());

        // First order
        mockMvc.perform(post("/api/v1/orders").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated());

        // Second order for same product
        mockMvc.perform(post("/api/v1/orders").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("ACTIVE_ORDER_EXISTS"));
    }

    @Test
    @WithMockUser(username = "seller_order_test", roles = "STUDENT")
    public void testSellerAcceptOrderAllocatesCompartment() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-TEST-ACCEPT");
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        OrderAcceptRequest acceptReq = new OrderAcceptRequest();
        acceptReq.setLockerId(locker.getId());

        mockMvc.perform(post("/api/v1/orders/" + order.getId() + "/accept").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(acceptReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AWAITING_DEPOSIT"))
                .andExpect(jsonPath("$.lockerId").value(locker.getId()))
                .andExpect(jsonPath("$.compartmentCode").value("CP-01"));

        Compartment updatedCompartment = compartmentRepository.findById(compartment.getId()).get();
        assertEquals(CompartmentStatus.RESERVED, updatedCompartment.getStatus());
    }

    @Test
    @WithMockUser(username = "other_order_test", roles = "STUDENT")
    public void testNonSellerCannotAcceptOrder() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-TEST-FORBIDDEN");
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        mockMvc.perform(post("/api/v1/orders/" + order.getId() + "/accept").with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED_ACTION"));
    }

    @Test
    @WithMockUser(username = "seller_order_test", roles = "STUDENT")
    public void testSellerRejectOrder() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-TEST-REJECT");
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        OrderRejectRequest rejectReq = new OrderRejectRequest();
        rejectReq.setReason("Out of stock or unavailable");

        mockMvc.perform(post("/api/v1/orders/" + order.getId() + "/reject").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(rejectReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    @WithMockUser(username = "buyer_order_test", roles = "STUDENT")
    public void testBuyerCancelOrder() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-TEST-CANCEL");
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        mockMvc.perform(post("/api/v1/orders/" + order.getId() + "/cancel").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = OrderStatus.class,
            mode = org.junit.jupiter.params.provider.EnumSource.Mode.EXCLUDE, names = "PENDING_SELLER")
    @WithMockUser(username = "buyer_order_test", roles = "STUDENT")
    void buyerCannotCancelOutsidePendingState(OrderStatus original) throws Exception {
        Order order = new Order();
        order.setOrderNumber("QA-CANCEL-" + original.ordinal());
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(original);
        order = orderRepository.saveAndFlush(order);
        mockMvc.perform(post("/api/v1/orders/" + order.getId() + "/cancel").with(csrf()))
                .andExpect(status().isBadRequest());
        org.junit.jupiter.api.Assertions.assertEquals(original,
                orderRepository.findById(order.getId()).orElseThrow().getStatus());
    }

    @Test
    public void testCompleteDepositAndPickupFlow() throws Exception {
        // 1. Create order
        Order order = new Order();
        order.setOrderNumber("ORD-TEST-FLOW-" + System.currentTimeMillis());
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        // 2. Seller accepts order
        OrderAcceptRequest acceptReq = new OrderAcceptRequest();
        acceptReq.setLockerId(locker.getId());
        orderService.acceptOrder(order.getId(), acceptReq, "seller_order_test");

        // 3. Seller deposits item
        orderService.depositOrder(order.getId(), "seller_order_test");

        // Verify compartment is OCCUPIED
        Compartment occComp = compartmentRepository.findById(compartment.getId()).get();
        assertEquals(CompartmentStatus.OCCUPIED, occComp.getStatus());

        // 4. Buyer views order detail and receives pickup code
        String rawPickupCode = orderService.getRawPickupCodeForTesting(order.getId());
        assertNotNull(rawPickupCode);
        assertEquals(6, rawPickupCode.length());

        // 5. Buyer picks up item with code
        OrderPickupRequest pickupReq = new OrderPickupRequest();
        pickupReq.setPickupCode(rawPickupCode);
        orderService.pickupOrder(order.getId(), pickupReq, "buyer_order_test");

        // Verify final statuses
        Order completedOrder = orderRepository.findById(order.getId()).get();
        assertEquals(OrderStatus.COMPLETED, completedOrder.getStatus());

        Compartment freedComp = compartmentRepository.findById(compartment.getId()).get();
        assertEquals(CompartmentStatus.AVAILABLE, freedComp.getStatus());

        Product soldProduct = productRepository.findById(product.getId()).get();
        assertEquals(ProductStatus.SOLD, soldProduct.getStatus());
    }

    @Test
    @WithMockUser(username = "seller_order_test", roles = "USER")
    public void testNoAvailableCompartmentFailsGracefully() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-NO-COMPARTMENT");
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        // Make compartment occupied so none is available
        compartment.setStatus(CompartmentStatus.OCCUPIED);
        compartmentRepository.saveAndFlush(compartment);

        OrderAcceptRequest acceptReq = new OrderAcceptRequest();
        acceptReq.setLockerId(locker.getId());

        mockMvc.perform(post("/api/v1/orders/" + order.getId() + "/accept").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(acceptReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("NO_AVAILABLE_COMPARTMENT"));
    }

    @Test
    public void testDoublePickupRejected() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-DOUBLE-PICKUP-" + System.currentTimeMillis());
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        orderService.acceptOrder(order.getId(), null, "seller_order_test");
        orderService.depositOrder(order.getId(), "seller_order_test");

        String rawCode = orderService.getRawPickupCodeForTesting(order.getId());
        OrderPickupRequest pickupReq = new OrderPickupRequest();
        pickupReq.setPickupCode(rawCode);

        // First pickup -> Success
        orderService.pickupOrder(order.getId(), pickupReq, "buyer_order_test");

        // Second pickup attempt -> Rejected
        Long orderId = order.getId();
        var error = org.junit.jupiter.api.Assertions.assertThrows(com.campushub.common.exception.AppException.class,
                () -> orderService.pickupOrder(orderId, pickupReq, "buyer_order_test"));
        assertEquals(com.campushub.common.exception.ErrorCode.INVALID_ORDER_STATUS, error.getErrorCode());
    }

    @Test
    public void testFailedPickupPinIncrementsAttemptsAndRejectsAfter5Attempts() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-PIN-ATTEMPTS-" + System.currentTimeMillis());
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        orderService.acceptOrder(order.getId(), null, "seller_order_test");
        orderService.depositOrder(order.getId(), "seller_order_test");

        OrderPickupRequest wrongReq = new OrderPickupRequest();
        wrongReq.setPickupCode("000000".equals(orderService.getRawPickupCodeForTesting(order.getId())) ? "111111" : "000000");

        // 4 failed attempts
        for (int i = 1; i <= 4; i++) {
            try {
                orderService.pickupOrder(order.getId(), wrongReq, "buyer_order_test");
            } catch (com.campushub.common.exception.AppException e) {
                assertEquals(com.campushub.common.exception.ErrorCode.INVALID_PICKUP_CODE, e.getErrorCode());
            }
            Order current = orderRepository.findById(order.getId()).get();
            assertEquals(i, current.getPickupAttempts());
            assertEquals(OrderStatus.READY_FOR_PICKUP, current.getStatus());
        }

        // 5th failed attempt should trigger PICKUP_ATTEMPTS_EXCEEDED
        try {
            orderService.pickupOrder(order.getId(), wrongReq, "buyer_order_test");
        } catch (com.campushub.common.exception.AppException e) {
            assertEquals(com.campushub.common.exception.ErrorCode.PICKUP_ATTEMPTS_EXCEEDED, e.getErrorCode());
        }

        Order finalOrder = orderRepository.findById(order.getId()).get();
        assertEquals(5, finalOrder.getPickupAttempts());
        assertEquals(OrderStatus.READY_FOR_PICKUP, finalOrder.getStatus());
        Compartment comp = compartmentRepository.findById(compartment.getId()).get();
        assertEquals(CompartmentStatus.OCCUPIED, comp.getStatus());
    }

    @Test
    public void testOrderExpirationRetainsOccupiedCompartmentAndAdminClearsIt() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-EXPIRE-TEST-" + System.currentTimeMillis());
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        orderService.acceptOrder(order.getId(), null, "seller_order_test");
        orderService.depositOrder(order.getId(), "seller_order_test");

        // Set deadline in the past
        order = orderRepository.findById(order.getId()).get();
        order.setPickupDeadline(java.time.LocalDateTime.now().minusHours(1));
        orderRepository.saveAndFlush(order);

        // Run expiration job
        orderService.checkAndExpireOrders();

        // Verify order is EXPIRED but compartment is still OCCUPIED
        Order expiredOrder = orderRepository.findById(order.getId()).get();
        assertEquals(OrderStatus.EXPIRED, expiredOrder.getStatus());

        Compartment comp = compartmentRepository.findById(compartment.getId()).get();
        assertEquals(CompartmentStatus.OCCUPIED, comp.getStatus());

        Product prod = productRepository.findById(product.getId()).get();
        assertNotNull(prod.getStatus());

        // Admin clears expired order
        orderService.adminClearExpiredOrder(order.getId());
        Order clearedOrder = orderRepository.findById(order.getId()).get();
        assertNotNull(clearedOrder.getClearedAt());

        Compartment freedComp = compartmentRepository.findById(compartment.getId()).get();
        assertEquals(CompartmentStatus.AVAILABLE, freedComp.getStatus());

        Product restoredProd = productRepository.findById(product.getId()).get();
        assertEquals(ProductStatus.HIDDEN, restoredProd.getStatus());
    }

    @Test
    public void testAesEncryptionPersistenceAndBuyerOnlyVisibility() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-AES-TEST-" + System.currentTimeMillis());
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        order = orderRepository.saveAndFlush(order);

        orderService.acceptOrder(order.getId(), null, "seller_order_test");
        orderService.depositOrder(order.getId(), "seller_order_test");

        Order deposited = orderRepository.findById(order.getId()).get();
        assertNotNull(deposited.getEncryptedPickupCode());

        // Buyer view order detail: pickupCode is populated
        var buyerDetail = orderService.getOrder(order.getId(), "buyer_order_test");
        assertNotNull(buyerDetail.getPickupCode());
        assertEquals(6, buyerDetail.getPickupCode().length());

        // Seller view order detail: pickupCode is null (hidden from seller)
        var sellerDetail = orderService.getOrder(order.getId(), "seller_order_test");
        org.junit.jupiter.api.Assertions.assertNull(sellerDetail.getPickupCode());
    }

    @Test
    public void testSellerFinancialsHiddenFromBuyer() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-PRIVACY-TEST-" + System.currentTimeMillis());
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setPlatformFee(new BigDecimal("15000.00"));
        order.setSellerPayout(new BigDecimal("135000.00"));
        order.setStatus(OrderStatus.PENDING_SELLER);
        final Order savedOrder = orderRepository.saveAndFlush(order);
        final Long targetOrderId = savedOrder.getId();

        // Buyer views order detail: platformFee and sellerPayout MUST be null
        var buyerDetail = orderService.getOrder(targetOrderId, "buyer_order_test");
        org.junit.jupiter.api.Assertions.assertNull(buyerDetail.getPlatformFee(), "Buyer must NOT see platform fee");
        org.junit.jupiter.api.Assertions.assertNull(buyerDetail.getSellerPayout(), "Buyer must NOT see seller payout");

        // Seller views order detail: platformFee and sellerPayout MUST be present
        var sellerDetail = orderService.getOrder(targetOrderId, "seller_order_test");
        org.junit.jupiter.api.Assertions.assertNotNull(sellerDetail.getPlatformFee(), "Seller must see platform fee");
        org.junit.jupiter.api.Assertions.assertNotNull(sellerDetail.getSellerPayout(), "Seller must see seller payout");
        assertEquals(new BigDecimal("15000.00"), sellerDetail.getPlatformFee());
        assertEquals(new BigDecimal("135000.00"), sellerDetail.getSellerPayout());

        // Buyer queries buying orders: items must NOT have platformFee or sellerPayout
        var buyingOrders = orderService.getBuyingOrders("buyer_order_test", org.springframework.data.domain.PageRequest.of(0, 10));
        var buyerOrderRes = buyingOrders.getContent().stream()
                .filter(o -> o.getId().equals(targetOrderId))
                .findFirst()
                .orElseThrow();
        org.junit.jupiter.api.Assertions.assertNull(buyerOrderRes.getPlatformFee(), "Buying list must NOT leak platform fee");
        org.junit.jupiter.api.Assertions.assertNull(buyerOrderRes.getSellerPayout(), "Buying list must NOT leak seller payout");

        // Seller queries selling orders: items MUST have platformFee and sellerPayout
        var sellingOrders = orderService.getSellingOrders("seller_order_test", org.springframework.data.domain.PageRequest.of(0, 10));
        var sellerOrderRes = sellingOrders.getContent().stream()
                .filter(o -> o.getId().equals(targetOrderId))
                .findFirst()
                .orElseThrow();
        org.junit.jupiter.api.Assertions.assertNotNull(sellerOrderRes.getPlatformFee(), "Selling list must have platform fee");
        org.junit.jupiter.api.Assertions.assertNotNull(sellerOrderRes.getSellerPayout(), "Selling list must have seller payout");
    }

    @Test
    @WithMockUser(username = "seller_order_test")
    public void testPendingSellingOrdersCount() throws Exception {
        long initialCount = orderService.getPendingSellingOrdersCount("seller_order_test");

        Order order = new Order();
        order.setOrderNumber("ORD-PENDING-COUNT-" + System.currentTimeMillis());
        order.setProduct(product);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setPriceSnapshot(product.getPrice());
        order.setStatus(OrderStatus.PENDING_SELLER);
        orderRepository.saveAndFlush(order);

        assertEquals(initialCount + 1, orderService.getPendingSellingOrdersCount("seller_order_test"));

        mockMvc.perform(get("/api/v1/orders/selling/pending-count"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(initialCount + 1));
    }
}
