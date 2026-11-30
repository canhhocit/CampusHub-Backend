package com.campushub.modules.locker;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.common.exception.ErrorCode;
import com.campushub.infrastructure.redis.RedisResilientService;
import com.campushub.modules.locker.dto.KioskDepositRequest;
import com.campushub.modules.locker.dto.KioskPickupRequest;
import com.campushub.modules.locker.dto.KioskSessionConfirmRequest;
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
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.entity.OrderType;
import com.campushub.modules.order.entity.PaymentStatus;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:kiosk-sim-it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=3000")
@AutoConfigureMockMvc
@Transactional
public class KioskSimulationIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private LockerRepository lockerRepository;
    @Autowired private CompartmentRepository compartmentRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private RedisResilientService redisResilientService;

    private User seller;
    private User buyer;
    private Locker lockerA;
    private Locker lockerB;
    private Compartment compA;
    private Compartment compB;
    private Product product;

    @BeforeEach
    public void setup() {
        redisResilientService.clearMemoryStore();

        seller = new User();
        seller.setUsername("kiosk_sim_seller_" + System.nanoTime());
        seller.setEmail("ks_seller_" + System.nanoTime() + "@test.com");
        seller.setPasswordHash("hash");
        seller.setFullName("Seller Sim");
        seller.setRole(Role.STUDENT);
        seller.setStatus(UserStatus.ACTIVE);
        seller = userRepository.save(seller);

        buyer = new User();
        buyer.setUsername("kiosk_sim_buyer_" + System.nanoTime());
        buyer.setEmail("ks_buyer_" + System.nanoTime() + "@test.com");
        buyer.setPasswordHash("hash");
        buyer.setFullName("Buyer Sim");
        buyer.setRole(Role.STUDENT);
        buyer.setStatus(UserStatus.ACTIVE);
        buyer = userRepository.save(buyer);

        lockerA = new Locker();
        lockerA.setCode("LCK_SIM_A_" + System.nanoTime());
        lockerA.setName("Trạm KTX Khu A");
        lockerA.setLocation("Sảnh A1");
        lockerA.setStatus(LockerStatus.ACTIVE);
        lockerA = lockerRepository.save(lockerA);

        lockerB = new Locker();
        lockerB.setCode("LCK_SIM_B_" + System.nanoTime());
        lockerB.setName("Trạm KTX Khu B");
        lockerB.setLocation("Sảnh B2");
        lockerB.setStatus(LockerStatus.ACTIVE);
        lockerB = lockerRepository.save(lockerB);

        compA = new Compartment();
        compA.setLocker(lockerA);
        compA.setCode("A01");
        compA.setStatus(CompartmentStatus.RESERVED);
        compA = compartmentRepository.save(compA);

        compB = new Compartment();
        compB.setLocker(lockerB);
        compB.setCode("B02");
        compB.setStatus(CompartmentStatus.RESERVED);
        compB = compartmentRepository.save(compB);

        List<Category> cats = categoryRepository.findByIsActiveTrueOrderByNameAsc();
        Category cat = cats.isEmpty() ? null : cats.get(0);
        if (cat == null) {
            cat = new Category();
            cat.setName("Sim Cat " + System.nanoTime());
            cat.setSlug("sim-cat-" + System.nanoTime());
            cat.setActive(true);
            cat = categoryRepository.save(cat);
        }

        product = new Product();
        product.setTitle("Máy tính Casio fx-580VN X");
        product.setDescription("Hàng chính hãng");
        product.setPrice(BigDecimal.valueOf(350000));
        product.setCategory(cat);
        product.setOwner(seller);
        product.setStatus(ProductStatus.ACTIVE);
        product = productRepository.save(product);
    }

    @Test
    public void testTwoPhaseDepositAndPickupWithSensorValidationAndReopen() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-SIM-" + System.nanoTime());
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setProduct(product);
        order.setLocker(lockerA);
        order.setCompartment(compA);
        order.setPriceSnapshot(product.getPrice());
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setStatus(OrderStatus.AWAITING_DEPOSIT);
        order = orderRepository.save(order);

        // 1. Phase 1 Deposit: Open door (order must still be AWAITING_DEPOSIT)
        MvcResult openDepositRes = mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/sessions/deposit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskDepositRequest(order.getOrderNumber()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.doorState").value("OPEN"))
                .andExpect(jsonPath("$.lockerName").value("Trạm KTX Khu A"))
                .andExpect(jsonPath("$.actionType").value("SELLER_DEPOSIT"))
                .andReturn();

        JsonNode openJson = objectMapper.readTree(openDepositRes.getResponse().getContentAsString());
        String depositToken = openJson.get("sessionToken").asText();
        assertNotNull(depositToken);
        assertEquals(OrderStatus.AWAITING_DEPOSIT, orderRepository.findById(order.getId()).orElseThrow().getStatus());

        // 2. Sensor check rejects empty compartment on deposit
        mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/sessions/" + depositToken + "/confirm")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskSessionConfirmRequest(false))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(ErrorCode.KIOSK_SENSOR_CHECK_FAILED.name()));

        // 3. Reopen latch succeeds while session is open
        mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/sessions/" + depositToken + "/reopen")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.doorState").value("OPEN"));

        // 4. Confirm deposit with item detected -> transitions to READY_FOR_PICKUP and OCCUPIED
        mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/sessions/" + depositToken + "/confirm")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskSessionConfirmRequest(true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.doorState").value("CLOSED"))
                .andExpect(jsonPath("$.orderStatus").value("READY_FOR_PICKUP"));

        Order afterDeposit = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(OrderStatus.READY_FOR_PICKUP, afterDeposit.getStatus());
        assertEquals(CompartmentStatus.OCCUPIED, compartmentRepository.findById(compA.getId()).orElseThrow().getStatus());

        // Set deterministic PIN for Phase 1 pickup verification
        afterDeposit.setPickupCodeHash(passwordEncoder.encode("654321"));
        orderRepository.save(afterDeposit);

        // 5. Phase 1 Pickup: Open door (order stays READY_FOR_PICKUP until door closes empty)
        MvcResult openPickupRes = mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/sessions/pickup")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskPickupRequest("654321"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.doorState").value("OPEN"))
                .andExpect(jsonPath("$.actionType").value("BUYER_PICKUP"))
                .andReturn();

        String pickupToken = objectMapper.readTree(openPickupRes.getResponse().getContentAsString()).get("sessionToken").asText();
        assertEquals(OrderStatus.READY_FOR_PICKUP, orderRepository.findById(order.getId()).orElseThrow().getStatus());

        // 6. Sensor check rejects pickup when item is still inside
        mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/sessions/" + pickupToken + "/confirm")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskSessionConfirmRequest(true))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(ErrorCode.KIOSK_SENSOR_CHECK_FAILED.name()));

        // 7. Confirm pickup with empty sensor -> COMPLETED and AVAILABLE
        mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/sessions/" + pickupToken + "/confirm")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskSessionConfirmRequest(false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.doorState").value("CLOSED"))
                .andExpect(jsonPath("$.orderStatus").value("COMPLETED"));

        assertEquals(OrderStatus.COMPLETED, orderRepository.findById(order.getId()).orElseThrow().getStatus());
        assertEquals(CompartmentStatus.AVAILABLE, compartmentRepository.findById(compA.getId()).orElseThrow().getStatus());
    }

    @Test
    public void testCrossLockerRentalReturnDepositAndPickup() throws Exception {
        Order rentalOrder = new Order();
        rentalOrder.setOrderNumber("ORD-RENT-RET-" + System.nanoTime());
        rentalOrder.setBuyer(buyer);
        rentalOrder.setSeller(seller);
        rentalOrder.setProduct(product);
        rentalOrder.setOrderType(OrderType.RENTAL);
        rentalOrder.setRentalDurationDays(3);
        rentalOrder.setDepositAmount(BigDecimal.valueOf(200000));
        rentalOrder.setPriceSnapshot(BigDecimal.valueOf(90000));
        rentalOrder.setPaymentStatus(PaymentStatus.PAID);
        rentalOrder.setLocker(lockerA);
        rentalOrder.setCompartment(compA);
        rentalOrder.setReturnCompartment(compB); // Returned to locker B (different from locker A)
        rentalOrder.setStatus(OrderStatus.AWAITING_RETURN_DEPOSIT);
        rentalOrder = orderRepository.save(rentalOrder);

        // Return deposit at locker B (2-phase)
        MvcResult openReturnRes = mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerB.getId() + "/sessions/deposit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskDepositRequest(rentalOrder.getOrderNumber()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actionType").value("RETURN_DEPOSIT"))
                .andExpect(jsonPath("$.compartmentCode").value("B02"))
                .andReturn();

        String returnToken = objectMapper.readTree(openReturnRes.getResponse().getContentAsString()).get("sessionToken").asText();

        mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerB.getId() + "/sessions/" + returnToken + "/confirm")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskSessionConfirmRequest(true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("READY_FOR_RETURN_PICKUP"));

        Order readyReturn = orderRepository.findById(rentalOrder.getId()).orElseThrow();
        readyReturn.setReturnPickupCodeHash(passwordEncoder.encode("778899"));
        orderRepository.save(readyReturn);

        // Owner picks up returned rental at locker B (verifies cross-locker query fix)
        mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerB.getId() + "/pickup")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskPickupRequest("778899"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actionType").value("RETURN_PICKUP"))
                .andExpect(jsonPath("$.orderStatus").value("COMPLETED"));

        assertEquals(OrderStatus.COMPLETED, orderRepository.findById(rentalOrder.getId()).orElseThrow().getStatus());
        assertEquals(CompartmentStatus.AVAILABLE, compartmentRepository.findById(compB.getId()).orElseThrow().getStatus());
    }

    @Test
    public void testRateLimitDoesNotLockOutDifferentClientIp() throws Exception {
        Order order = new Order();
        order.setOrderNumber("ORD-RL-ISO-" + System.nanoTime());
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setProduct(product);
        order.setLocker(lockerA);
        order.setCompartment(compA);
        order.setPriceSnapshot(product.getPrice());
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setStatus(OrderStatus.READY_FOR_PICKUP);
        order.setPickupCodeHash(passwordEncoder.encode("112233"));
        orderRepository.save(order);

        KioskPickupRequest wrongReq = new KioskPickupRequest("999999");
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/pickup")
                            .with(csrf())
                            .header("X-Forwarded-For", "10.0.0.1")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(wrongReq)))
                    .andExpect(status().isBadRequest());
        }

        // Attacker IP is blocked (429)
        mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/pickup")
                        .with(csrf())
                        .header("X-Forwarded-For", "10.0.0.1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(wrongReq)))
                .andExpect(status().isTooManyRequests());

        // Legitimate user from another IP can still pick up smoothly (200)
        mockMvc.perform(post("/api/v1/kiosk/lockers/" + lockerA.getId() + "/pickup")
                        .with(csrf())
                        .header("X-Forwarded-For", "10.0.0.2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new KioskPickupRequest("112233"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }
}
