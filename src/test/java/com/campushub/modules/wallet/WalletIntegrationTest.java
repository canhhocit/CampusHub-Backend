package com.campushub.modules.wallet;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.dispute.dto.DisputeCreateRequest;
import com.campushub.modules.dispute.dto.DisputeResolveRequest;
import com.campushub.modules.dispute.enums.DisputeReason;
import com.campushub.modules.dispute.enums.DisputeStatus;
import com.campushub.modules.dispute.repository.OrderDisputeRepository;
import com.campushub.modules.dispute.service.DisputeService;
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
import com.campushub.modules.order.dto.OrderPickupRequest;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.entity.OrderType;
import com.campushub.modules.order.entity.PaymentStatus;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.order.service.OrderService;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.campushub.modules.wallet.dto.AdminPayoutActionRequest;
import com.campushub.modules.wallet.dto.UserBankAccountRequest;
import com.campushub.modules.wallet.dto.WithdrawalRequestDto;
import com.campushub.modules.wallet.entity.PayoutRequest;
import com.campushub.modules.wallet.entity.Wallet;
import com.campushub.modules.wallet.enums.PayoutStatus;
import com.campushub.modules.wallet.enums.TransactionType;
import com.campushub.modules.wallet.repository.PayoutRequestRepository;
import com.campushub.modules.wallet.repository.UserBankAccountRepository;
import com.campushub.modules.wallet.repository.WalletRepository;
import com.campushub.modules.wallet.repository.WalletTransactionRepository;
import com.campushub.modules.wallet.service.PayoutAdminService;
import com.campushub.modules.wallet.service.PayOsTransfers;
import org.springframework.transaction.support.TransactionTemplate;
import vn.payos.model.v1.payouts.*;
import vn.payos.service.blocking.v1.payouts.PayoutsService;
import static org.mockito.Mockito.*;
import com.campushub.modules.wallet.service.WalletService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:wallet-it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=3000",
        "app.bank-lookup.enabled=false"
})
@AutoConfigureMockMvc
public class WalletIntegrationTest {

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

    @Autowired
    private WalletService walletService;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private WalletTransactionRepository walletTransactionRepository;

    @Autowired
    private PayoutRequestRepository payoutRequestRepository;

    @Autowired
    private DisputeService disputeService;

    @Autowired
    private OrderDisputeRepository disputeRepository;

    private User buyer;
    private User seller;
    private Locker locker;
    private Compartment compartment;
    private Category category;

    @BeforeEach
    void setUp() {
        buyer = userRepository.findByUsername("wallet_buyer").orElseGet(() -> {
            User u = new User();
            u.setUsername("wallet_buyer");
            u.setEmail("wallet_buyer@test.com");
            u.setPasswordHash("hash");
            u.setFullName("Wallet Buyer");
            u.setRole(Role.STUDENT);
            u.setStatus(UserStatus.ACTIVE);
            return userRepository.save(u);
        });

        seller = userRepository.findByUsername("wallet_seller").orElseGet(() -> {
            User u = new User();
            u.setUsername("wallet_seller");
            u.setEmail("wallet_seller@test.com");
            u.setPasswordHash("hash");
            u.setFullName("Wallet Seller");
            u.setRole(Role.STUDENT);
            u.setStatus(UserStatus.ACTIVE);
            return userRepository.save(u);
        });

        userRepository.findByUsername("wallet_admin").orElseGet(() -> {
            User u = new User();
            u.setUsername("wallet_admin");
            u.setEmail("wallet_admin@test.com");
            u.setPasswordHash("hash");
            u.setFullName("Wallet Admin");
            u.setRole(Role.ADMIN);
            u.setStatus(UserStatus.ACTIVE);
            return userRepository.save(u);
        });

        walletRepository.findByUserId(seller.getId()).ifPresent(w -> {
            w.setBalance(BigDecimal.ZERO);
            w.setFrozenBalance(BigDecimal.ZERO);
            walletRepository.save(w);
        });
        walletRepository.findByUserId(buyer.getId()).ifPresent(w -> {
            w.setBalance(BigDecimal.ZERO);
            w.setFrozenBalance(BigDecimal.ZERO);
            walletRepository.save(w);
        });

        category = new Category();
        category.setName("Category Wallet " + System.nanoTime());
        category.setSlug("cat-wallet-" + System.nanoTime());
        category.setActive(true);
        category = categoryRepository.save(category);

        locker = new Locker();
        locker.setName("Locker Wallet " + System.nanoTime());
        locker.setCode("LK-W-" + System.nanoTime());
        locker.setLocation("D9 Building");
        locker.setStatus(LockerStatus.ACTIVE);
        locker = lockerRepository.save(locker);

        compartment = new Compartment();
        compartment.setLocker(locker);
        compartment.setCode("W-01-" + System.nanoTime());
        compartment.setStatus(CompartmentStatus.AVAILABLE);
        compartment = compartmentRepository.save(compartment);
    }

    @Test
    void testCreditOrderPayoutOnPurchaseCompletion() {
        Product product = new Product();
        product.setTitle("Calculus Book");
        product.setDescription("Calculus 1");
        product.setPrice(new BigDecimal("200000.00"));
        product.setCategory(category);
        product.setOwner(seller);
        product.setStatus(ProductStatus.ACTIVE);
        product = productRepository.save(product);

        Order order = new Order();
        order.setOrderNumber("ORD-W-P-" + System.nanoTime());
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setProduct(product);
        order.setPriceSnapshot(product.getPrice());
        order.setPlatformFee(new BigDecimal("10000.00"));
        order.setSellerPayout(new BigDecimal("190000.00"));
        order.setOrderType(OrderType.PURCHASE);
        order.setStatus(OrderStatus.PENDING_SELLER);
        order.setPaymentStatus(PaymentStatus.PAID);
        order = orderRepository.save(order);

        // Generate and record pickup code for testing
        orderService.acceptOrder(order.getId(), null, seller.getUsername());
        orderService.depositOrder(order.getId(), seller.getUsername());
        String pin = orderService.getRawPickupCodeForTesting(order.getId());

        OrderPickupRequest pickupReq = new OrderPickupRequest();
        pickupReq.setPickupCode(pin);

        // Buyer picks up
        orderService.pickupOrder(order.getId(), pickupReq, buyer.getUsername());

        // Verify order is completed
        Order completed = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(OrderStatus.COMPLETED, completed.getStatus());

        // Verify seller wallet is credited with exact payout
        Wallet sellerWallet = walletRepository.findByUserId(seller.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("190000.00").compareTo(sellerWallet.getBalance()));

        // Verify transaction is recorded
        assertTrue(walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_PAYOUT));

        // Verify idempotency: calling credit again does not double-credit
        walletService.creditOrderPayout(completed);
        sellerWallet = walletRepository.findByUserId(seller.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("190000.00").compareTo(sellerWallet.getBalance()));
    }

    @Test
    @WithMockUser(username = "wallet_seller")
    void disabledBankLookupNeverVerifiesAnAccount() throws Exception {
        mockMvc.perform(post("/api/v1/wallet/bank-accounts/lookup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"bankCode":"VCB","accountNumber":"0123456789"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(false))
                .andExpect(jsonPath("$.accountName").doesNotExist());

        mockMvc.perform(post("/api/v1/wallet/bank-accounts/lookup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"bankCode":"VCB","accountNumber":""}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "wallet_seller")
    void testWalletApiAndWithdrawalLifecycle() throws Exception {
        // Ensure seller has wallet with balance
        Wallet wallet = walletService.getOrCreateWallet(seller.getId());
        wallet.setBalance(new BigDecimal("300000.00"));
        walletRepository.save(wallet);

        // 1. GET /api/v1/wallet/me
        mockMvc.perform(get("/api/v1/wallet/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("wallet_seller"))
                .andExpect(jsonPath("$.balance").value(300000.0));

        // 2. Add bank account: POST /api/v1/wallet/bank-accounts
        UserBankAccountRequest bankReq = new UserBankAccountRequest();
        bankReq.setBankCode("VCB");
        bankReq.setBankName("Vietcombank");
        bankReq.setAccountNumber("0123456789");
        bankReq.setAccountName("NGUYEN VAN A");
        bankReq.setDefault(true);

        mockMvc.perform(post("/api/v1/wallet/bank-accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(bankReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bankCode").value("VCB"))
                .andExpect(jsonPath("$.accountNumber").value("0123456789"));

        // 3. Request withdrawal: POST /api/v1/wallet/withdraw (100,000 VND)
        WithdrawalRequestDto withdrawReq = new WithdrawalRequestDto();
        withdrawReq.setAmount(new BigDecimal("100000.00"));
        withdrawReq.setRequestId(java.util.UUID.randomUUID());

        mockMvc.perform(post("/api/v1/wallet/withdraw")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(withdrawReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(100000.0))
                .andExpect(jsonPath("$.status").value("PENDING"));

        mockMvc.perform(post("/api/v1/wallet/withdraw")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(withdrawReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(100000.0));

        withdrawReq.setAmount(new BigDecimal("120000"));
        mockMvc.perform(post("/api/v1/wallet/withdraw")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(withdrawReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("WITHDRAWAL_REQUEST_CONFLICT"));

        // Check wallet balances: balance should be 200,000, frozenBalance should be 100,000
        Wallet updatedWallet = walletRepository.findByUserId(seller.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("200000.00").compareTo(updatedWallet.getBalance()));
        assertEquals(0, new BigDecimal("100000.00").compareTo(updatedWallet.getFrozenBalance()));

        // 4. Test withdrawal below minimum (5,000 VND < 10,000 VND)
        WithdrawalRequestDto tooLow = new WithdrawalRequestDto();
        tooLow.setAmount(new BigDecimal("5000.00"));
        mockMvc.perform(post("/api/v1/wallet/withdraw")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(tooLow)))
                .andExpect(status().isBadRequest());

        // 5. Test withdrawal exceeding balance (500,000 VND > 200,000 VND)
        WithdrawalRequestDto excessive = new WithdrawalRequestDto();
        excessive.setAmount(new BigDecimal("500000.00"));
        mockMvc.perform(post("/api/v1/wallet/withdraw")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(excessive)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INSUFFICIENT_WALLET_BALANCE"));
    }

    @Test
    void refundWithdrawalMustMatchAmountAndCanOnlyBeLinkedOnce() {
        Order order = settlementOrder(OrderStatus.COMPLETED);
        walletService.refundOrderPayment(order, "test");
        Wallet wallet = walletRepository.findByUserId(buyer.getId()).orElseThrow();
        var refund = walletTransactionRepository.findByWalletIdOrderByCreatedAtDesc(
                wallet.getId(), org.springframework.data.domain.Pageable.unpaged()).stream()
                .filter(tx -> order.getId().equals(tx.getOrderId())).findFirst().orElseThrow();
        UserBankAccountRequest bank = new UserBankAccountRequest();
        bank.setAccountName("WALLET BUYER");
        bank.setBankCode("MB");
        bank.setAccountNumber("012345678");
        bank.setDefault(true);
        var account = walletService.saveBankAccount(buyer.getUsername(), bank);
        WithdrawalRequestDto req = new WithdrawalRequestDto();
        req.setBankAccountId(account.getId());
        req.setRefundTransactionId(refund.getId());
        req.setAmount(refund.getAmount().subtract(BigDecimal.ONE));
        assertThrows(AppException.class, () -> walletService.requestWithdrawal(buyer.getUsername(), req));
        req.setAmount(refund.getAmount());
        var payout = walletService.requestWithdrawal(buyer.getUsername(), req);
        assertEquals(payout.getId(), walletTransactionRepository.findById(refund.getId()).orElseThrow().getPayoutRequestId());
        assertThrows(AppException.class, () -> walletService.requestWithdrawal(buyer.getUsername(), req));
    }

    @Autowired
    private PayoutAdminService payoutAdmin;

    @Test
    void timeoutThenUnknownBankResultNeverResubmitsAndOnlyMatchingResultSettles(
            @Autowired TransactionTemplate transactions) {
        var api = mock(PayoutsService.class);
        PayOsTransfers worker = new PayOsTransfers(payoutRequestRepository, payoutAdmin, transactions, api);
        Wallet wallet = walletService.getOrCreateWallet(seller.getId());
        wallet.setBalance(new BigDecimal("100000"));
        wallet.setFrozenBalance(new BigDecimal("50000"));
        walletRepository.save(wallet);
        PayoutRequest p = new PayoutRequest();
        p.setUser(seller);
        p.setAmount(new BigDecimal("50000"));
        p.setBankCode("MB");
        p.setAccountNumber("012345678");
        p.setAccountName("WALLET SELLER");
        Long id = payoutRequestRepository.save(p).getId();
        String ref = payoutAdmin.queue(id, "wallet_admin", null).getReferenceCode();
        when(api.create(any(PayoutRequests.class), eq(ref))).thenThrow(new RuntimeException("timeout"));
        worker.reconcile();
        var claimed = payoutRequestRepository.findById(id).orElseThrow();
        assertNotNull(claimed.getPayosCheckedAt());
        assertEquals(PayoutStatus.PROCESSING, claimed.getStatus());
        worker.reconcile();
        verify(api, never()).list(any(GetPayoutListParams.class));

        var transfer = PayoutTransaction.builder().id("qa-tx").referenceId(ref)
                .description("QA").amount(50000L).toAccountNumber("012345678")
                .toBin("970422").state(PayoutTransactionState.SUCCEEDED).build();
        var result = Payout.builder().id("qa-result").referenceId(ref).transactions(java.util.List.of(transfer))
                .approvalState(PayoutApprovalState.COMPLETED).createdAt("2026-01-01T00:00:00Z").build();
        vn.payos.core.Page<Payout> page = mock(vn.payos.core.Page.class);
        when(api.list(any(GetPayoutListParams.class))).thenReturn(page);
        when(page.getItems()).thenReturn(java.util.List.of()).thenReturn(java.util.List.of(result));
        when(api.get("qa-result")).thenReturn(result);
        for (int lookup = 0; lookup < 2; lookup++) {
            var pending = payoutRequestRepository.findById(id).orElseThrow();
            assertEquals(PayoutStatus.PROCESSING, pending.getStatus());
            assertEquals(0, new BigDecimal("50000").compareTo(
                    walletRepository.findByUserId(seller.getId()).orElseThrow().getFrozenBalance()));
            pending.setPayosCheckedAt(java.time.LocalDateTime.now().minusMinutes(1));
            payoutRequestRepository.save(pending);
            worker.reconcile();
        }
        worker.reconcile();
        verify(api, times(1)).create(any(PayoutRequests.class), eq(ref));
        verify(api, times(2)).list(any(GetPayoutListParams.class));
        assertEquals(PayoutStatus.COMPLETED, payoutRequestRepository.findById(id).orElseThrow().getStatus());
        var settled = walletRepository.findByUserId(seller.getId()).orElseThrow();
        assertEquals(0, settled.getFrozenBalance().signum());
        assertEquals(0, new BigDecimal("100000").compareTo(settled.getBalance()));
    }

    @Test
    void processingLocksFundsUntilMatchingSettlementAndIgnoresDuplicates() {
        Wallet wallet = walletService.getOrCreateWallet(seller.getId());
        wallet.setBalance(new BigDecimal("100000"));
        wallet.setFrozenBalance(new BigDecimal("100000"));
        walletRepository.save(wallet);
        for (boolean success : new boolean[]{true, false}) {
            PayoutRequest p = new PayoutRequest();
            p.setUser(seller);
            p.setAmount(new BigDecimal("50000"));
            p.setBankCode("MB");
            p.setAccountNumber("012345678");
            p.setAccountName("WALLET SELLER");
            Long id = payoutRequestRepository.save(p).getId();
            String ref = payoutAdmin.queue(id, "wallet_admin", null).getReferenceCode();
            assertThrows(AppException.class, () -> payoutAdmin.queue(id, "wallet_admin", null));
            assertThrows(AppException.class, () -> payoutAdmin.rejectPayout(id, "wallet_admin", null));
            assertThrows(AppException.class, () -> payoutAdmin.approvePayout(id, "wallet_admin", null));
            payoutAdmin.settle(id, "wrong", success);
            assertEquals(PayoutStatus.PROCESSING, payoutRequestRepository.findById(id).orElseThrow().getStatus());
            payoutAdmin.settle(id, ref, success);
            payoutAdmin.settle(id, ref, !success);
            assertEquals(success ? PayoutStatus.COMPLETED : PayoutStatus.REJECTED,
                    payoutRequestRepository.findById(id).orElseThrow().getStatus());
        }
        Wallet settled = walletRepository.findByUserId(seller.getId()).orElseThrow();
        assertEquals(0, settled.getFrozenBalance().signum());
        assertEquals(0, new BigDecimal("150000").compareTo(settled.getBalance()));
    }

    @Test
    @WithMockUser(username = "wallet_admin", roles = {"ADMIN"})
    void testAdminApproveAndRejectPayout() throws Exception {
        // Prepare pending payout for seller
        Wallet wallet = walletService.getOrCreateWallet(seller.getId());
        wallet.setBalance(new BigDecimal("150000.00"));
        wallet.setFrozenBalance(new BigDecimal("50000.00"));
        walletRepository.save(wallet);

        PayoutRequest payout = new PayoutRequest();
        payout.setUser(seller);
        payout.setAmount(new BigDecimal("50000.00"));
        payout.setBankCode("MB");
        payout.setAccountNumber("99998888");
        payout.setAccountName("WALLET SELLER");
        payout.setStatus(PayoutStatus.PENDING);
        payout = payoutRequestRepository.save(payout);

        // 1. Admin views pending payouts
        mockMvc.perform(get("/api/v1/admin/payouts?status=PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());

        // 2. Admin approves payout
        AdminPayoutActionRequest approveReq = new AdminPayoutActionRequest();
        approveReq.setReferenceCode("MB-FT-12345678");
        approveReq.setNote("Chuyển khoản thành công");

        mockMvc.perform(post("/api/v1/admin/payouts/" + payout.getId() + "/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(approveReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.referenceCode").value("MB-FT-12345678"));

        Wallet afterApproval = walletRepository.findByUserId(seller.getId()).orElseThrow();
        assertEquals(0, BigDecimal.ZERO.compareTo(afterApproval.getFrozenBalance()));
        assertEquals(0, new BigDecimal("150000.00").compareTo(afterApproval.getBalance()));

        // 3. Test Admin rejection flow with another request
        afterApproval.setFrozenBalance(new BigDecimal("30000.00"));
        walletRepository.save(afterApproval);

        PayoutRequest rejectTarget = new PayoutRequest();
        rejectTarget.setUser(seller);
        rejectTarget.setAmount(new BigDecimal("30000.00"));
        rejectTarget.setBankCode("MB");
        rejectTarget.setAccountNumber("99998888");
        rejectTarget.setAccountName("WALLET SELLER");
        rejectTarget.setStatus(PayoutStatus.PENDING);
        rejectTarget = payoutRequestRepository.save(rejectTarget);

        AdminPayoutActionRequest rejectReq = new AdminPayoutActionRequest();
        rejectReq.setNote("Sai so tai khoan ngan hang");

        mockMvc.perform(post("/api/v1/admin/payouts/" + rejectTarget.getId() + "/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(rejectReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        Wallet afterRejection = walletRepository.findByUserId(seller.getId()).orElseThrow();
        assertEquals(0, BigDecimal.ZERO.compareTo(afterRejection.getFrozenBalance()));
        // The 30,000 VND should have been returned to available balance (150,000 + 30,000 = 180,000)
        assertEquals(0, new BigDecimal("180000.00").compareTo(afterRejection.getBalance()));
    }

    @Test
    void testCreditOrderPayoutAndDepositRefundOnRentalReturn() {
        Product rentalProduct = new Product();
        rentalProduct.setTitle("Calculus Book Rental");
        rentalProduct.setDescription("Rental");
        rentalProduct.setPrice(new BigDecimal("50000.00"));
        rentalProduct.setCategory(category);
        rentalProduct.setOwner(seller);
        rentalProduct.setStatus(ProductStatus.ACTIVE);
        rentalProduct = productRepository.save(rentalProduct);

        Order rentalOrder = new Order();
        rentalOrder.setOrderNumber("ORD-W-R-" + System.nanoTime());
        rentalOrder.setBuyer(buyer);
        rentalOrder.setSeller(seller);
        rentalOrder.setProduct(rentalProduct);
        rentalOrder.setPriceSnapshot(new BigDecimal("100000.00"));
        rentalOrder.setDepositAmount(new BigDecimal("200000.00"));
        rentalOrder.setPlatformFee(new BigDecimal("10000.00"));
        rentalOrder.setSellerPayout(new BigDecimal("90000.00"));
        rentalOrder.setOrderType(OrderType.RENTAL);
        rentalOrder.setStatus(OrderStatus.RENTING);
        rentalOrder.setPaymentStatus(PaymentStatus.PAID);
        rentalOrder.setDueReturnAt(java.time.LocalDateTime.now().plusDays(2));
        rentalOrder = orderRepository.save(rentalOrder);

        // Ensure compartment is available for return
        compartment.setStatus(CompartmentStatus.AVAILABLE);
        compartment = compartmentRepository.save(compartment);

        // Buyer initiates return
        var returnReq = new com.campushub.modules.order.dto.OrderReturnRequest();
        returnReq.setLockerId(locker.getId());
        returnReq.setCompartmentId(compartment.getId());
        orderService.initiateReturn(rentalOrder.getId(), returnReq, buyer.getUsername());

        // Buyer deposits return in locker
        orderService.depositReturn(rentalOrder.getId(), buyer.getUsername());
        String sellerPickupCode = orderService.getOrder(rentalOrder.getId(), seller.getUsername()).getPickupCode();

        // Record initial wallet balances
        BigDecimal sellerInitialBalance = walletRepository.findByUserId(seller.getId())
                .map(Wallet::getBalance).orElse(BigDecimal.ZERO);
        BigDecimal buyerInitialBalance = walletRepository.findByUserId(buyer.getId())
                .map(Wallet::getBalance).orElse(BigDecimal.ZERO);

        // Seller picks up returned item
        OrderPickupRequest sellerPickupReq = new OrderPickupRequest();
        sellerPickupReq.setPickupCode(sellerPickupCode);
        orderService.pickupReturn(rentalOrder.getId(), sellerPickupReq, seller.getUsername());

        // Check order completed
        Order completedRental = orderRepository.findById(rentalOrder.getId()).orElseThrow();
        assertEquals(OrderStatus.COMPLETED, completedRental.getStatus());

        assertNotNull(completedRental.inspectionDeadline);
        assertFalse(walletTransactionRepository.existsByOrderIdAndType(rentalOrder.getId(), TransactionType.ORDER_PAYOUT));
        assertFalse(walletTransactionRepository.existsByOrderIdAndType(rentalOrder.getId(), TransactionType.DEPOSIT_REFUND));
        Long id = completedRental.getId();
        assertThrows(AppException.class, () -> rentals.inspect(id, buyer.getUsername()));
        rentals.inspect(id, seller.getUsername());
        rentals.inspect(id, seller.getUsername());

        // Verify seller received payout (90,000 VND)
        Wallet sellerWallet = walletRepository.findByUserId(seller.getId()).orElseThrow();
        assertEquals(0, sellerInitialBalance.add(new BigDecimal("90000.00")).compareTo(sellerWallet.getBalance()));
        assertTrue(walletTransactionRepository.existsByOrderIdAndType(rentalOrder.getId(), TransactionType.ORDER_PAYOUT));

        // Verify buyer received deposit refund (200,000 VND)
        Wallet buyerWallet = walletRepository.findByUserId(buyer.getId()).orElseThrow();
        assertEquals(0, buyerInitialBalance.add(new BigDecimal("200000.00")).compareTo(buyerWallet.getBalance()));
        assertTrue(walletTransactionRepository.existsByOrderIdAndType(rentalOrder.getId(), TransactionType.DEPOSIT_REFUND));
    }

    @Test
    @WithMockUser(username = "wallet_buyer", roles = {"STUDENT"})
    void testNonAdminCannotApprovePayout() throws Exception {
        mockMvc.perform(post("/api/v1/admin/payouts/1/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void testPaidOrderCancellationRefundsBuyerWallet() {
        BigDecimal initialBuyerBalance = walletRepository.findByUserId(buyer.getId())
                .map(Wallet::getBalance).orElse(BigDecimal.ZERO);

        Product prod = new Product();
        prod.setTitle("Refund Test Item");
        prod.setDescription("Description");
        prod.setPrice(new BigDecimal("120000.00"));
        prod.setCategory(category);
        prod.setOwner(seller);
        prod.setStatus(ProductStatus.ACTIVE);
        prod = productRepository.save(prod);

        Order order = new Order();
        order.setOrderNumber("ORD-REFUND-" + System.nanoTime());
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setProduct(prod);
        order.setPriceSnapshot(new BigDecimal("120000.00"));
        order.setStatus(OrderStatus.PENDING_SELLER);
        order.setPaymentStatus(PaymentStatus.PAID);
        order = orderRepository.save(order);

        // Buyer cancels order
        orderService.cancelOrder(order.getId(), buyer.getUsername());

        // Verify order is cancelled
        Order cancelled = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(OrderStatus.CANCELLED, cancelled.getStatus());

        // Verify buyer received full refund into wallet
        Wallet buyerWallet = walletRepository.findByUserId(buyer.getId()).orElseThrow();
        assertEquals(0, initialBuyerBalance.add(new BigDecimal("120000.00")).compareTo(buyerWallet.getBalance()));
        assertTrue(walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_REFUND));
    }

    @Autowired
    private com.campushub.modules.wallet.service.FinanceReport report;

    @Test
    @WithMockUser(username = "wallet_admin", roles = "ADMIN")
    void financeCountsHeldMoneyOnceAndOnlyRecognizesSettledFees() throws Exception {
        var before = report.summary();
        Order order = settlementOrder(OrderStatus.COMPLETED);
        Long dispute = openDispute(order);
        var held = report.summary();
        assertEquals(0, held.heldPrices().subtract(before.heldPrices()).compareTo(new BigDecimal("100000")));
        assertEquals(0, held.heldDeposits().subtract(before.heldDeposits()).compareTo(new BigDecimal("200000")));
        assertEquals(0, held.disputedFunds().subtract(before.disputedFunds()).compareTo(new BigDecimal("300000")));
        assertEquals(0, held.totalLiabilities().subtract(before.totalLiabilities()).compareTo(new BigDecimal("300000")));
        assertEquals(0, held.earnedFees().compareTo(before.earnedFees()));
        resolve(dispute, DisputeStatus.RESOLVED_PAYOUT_SELLER);
        walletService.creditOrderPayout(order);
        var after = report.summary();
        assertEquals(0, after.earnedFees().subtract(before.earnedFees()).compareTo(new BigDecimal("10000")));
        assertEquals(0, after.totalLiabilities().subtract(before.totalLiabilities()).compareTo(new BigDecimal("290000")));
        assertEquals(0, after.heldDeposits().compareTo(before.heldDeposits()));
        mockMvc.perform(get("/api/v1/admin/finance/summary")).andExpect(status().isOk())
                .andExpect(jsonPath("$.earnedFees").isNumber());
    }

    @Test
    @WithMockUser(username = "wallet_seller", roles = "STUDENT")
    void studentCannotReadFinanceSummary() throws Exception {
        mockMvc.perform(get("/api/v1/admin/finance/summary")).andExpect(status().isForbidden());
    }

    @Test
    void cappedRentalFeeStillSettlesExactlyOnce() {
        var before = report.summary();
        Order order = settlementOrder(OrderStatus.COMPLETED);
        order.setPlatformFee(order.getPriceSnapshot());
        order.setSellerPayout(BigDecimal.ZERO);
        orderRepository.save(order);
        walletService.creditOrderPayout(order);
        walletService.creditOrderPayout(order);
        walletService.refundRentalDeposit(order);
        assertEquals(0, report.summary().earnedFees().subtract(before.earnedFees()).compareTo(order.getPriceSnapshot()));
        assertBalance(seller, "0");
        assertBalance(buyer, "200000");
        assertThrows(AppException.class, () -> walletService.refundOrderPayment(order, "duplicate"));
    }

    @Test
    void adminCannotApproveOwnWithdrawalManuallyOrViaPayOs() {
        PayoutRequest p = new PayoutRequest();
        p.setUser(userRepository.findByUsername("wallet_admin").orElseThrow());
        p.setAmount(new BigDecimal("50000"));
        p.setBankCode("MB");
        p.setAccountNumber("012345678");
        p.setAccountName("WALLET ADMIN");
        Long id = payoutRequestRepository.save(p).getId();
        var request = new AdminPayoutActionRequest();
        request.setReferenceCode("TEST-SELF");
        assertEquals(ErrorCode.UNAUTHORIZED_ACTION, assertThrows(AppException.class,
                () -> payoutAdmin.approvePayout(id, "wallet_admin", request)).getErrorCode());
        assertEquals(ErrorCode.UNAUTHORIZED_ACTION, assertThrows(AppException.class,
                () -> payoutAdmin.queue(id, "wallet_admin", null)).getErrorCode());
        assertEquals(PayoutStatus.PENDING, payoutRequestRepository.findById(id).orElseThrow().getStatus());
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.campushub.common.email.EmailService emailService;

    @Autowired
    private com.campushub.modules.admin.service.SystemSettingService settings;

    @Test
    void roundsHalfDongOnceOnTotalAndRejectsOutOfRangeFee() {
        var sale = settings.calculateFees(OrderType.PURCHASE, new BigDecimal("100010"), null, null, null);
        assertEquals(0, new BigDecimal("5001").compareTo(sale.platformFee()));
        var rent = settings.calculateFees(OrderType.RENTAL, null, new BigDecimal("10005"), BigDecimal.TEN, 3);
        assertEquals(0, new BigDecimal("3002").compareTo(rent.platformFee()));
        var bad = new com.campushub.modules.admin.dto.UpdateFeeConfigRequest(BigDecimal.TEN,
                com.campushub.modules.admin.entity.FeeMode.PERCENT, new BigDecimal("101"));
        assertEquals(ErrorCode.INVALID_FEE_PERCENT, assertThrows(AppException.class,
                () -> settings.updateFeeConfig(bad)).getErrorCode());
    }

    @Test
    void refundAndFreezeMoveLiabilitiesWithoutCreatingRevenue() {
        var order = settlementOrder(OrderStatus.RENTING);
        var held = report.summary();
        walletService.refundOrderPayment(order, "cancel");
        var wallet = walletRepository.findByUserId(buyer.getId()).orElseThrow();
        wallet.setBalance(new BigDecimal("250000"));
        wallet.setFrozenBalance(new BigDecimal("50000"));
        walletRepository.save(wallet);
        var after = report.summary();
        assertEquals(0, held.totalLiabilities().compareTo(after.totalLiabilities()));
        assertEquals(0, held.earnedFees().compareTo(after.earnedFees()));
        assertEquals(0, after.frozenBalances().subtract(held.frozenBalances()).compareTo(new BigDecimal("50000")));
    }

    @Autowired
    private com.campushub.modules.order.service.RentalSettlement rentals;

    @Test
    void expiredPickupAtDoorRefundsOnlyOnce() {
        var o = settlementOrder(OrderStatus.READY_FOR_PICKUP);
        o.setPickupDeadline(java.time.LocalDateTime.now().minusMinutes(1));
        orderRepository.save(o);
        assertThrows(com.campushub.modules.order.service.PickupValidationException.class,
                () -> orderService.pickupOrder(o.getId(), new OrderPickupRequest(), buyer.getUsername()));
        orderService.checkAndExpireOrders();
        assertEquals(PaymentStatus.REFUNDED, orderRepository.findById(o.getId()).orElseThrow().getPaymentStatus());
        assertBalance(buyer, "300000");
    }

    @Test
    void openDisputeAlsoBlocksDirectRefundAndAutomaticExpiration() {
        var o = settlementOrder(OrderStatus.READY_FOR_PICKUP);
        o.setPickupDeadline(java.time.LocalDateTime.now().minusMinutes(1));
        orderRepository.save(o);
        openDispute(o);
        assertThrows(AppException.class, () -> walletService.refundOrderPayment(o, "blocked"));
        orderService.checkAndExpireOrders();
        assertEquals(OrderStatus.READY_FOR_PICKUP, orderRepository.findById(o.getId()).orElseThrow().getStatus());
        assertBalance(buyer, "0");
    }

    @Test
    void schedulerSettlesAfterDeadlineEvenWithLateReport() {
        var o = settlementOrder(OrderStatus.COMPLETED);
        o.beginInspection();
        orderRepository.save(o);
        rentals.inspect(o.getId(), null);
        assertBalance(seller, "0");
        o = orderRepository.findById(o.getId()).orElseThrow();
        o.inspectionDeadline = java.time.Instant.now().minusSeconds(3);
        orderRepository.save(o);
        Long id = openDispute(o);
        assertEquals(DisputeStatus.RECONCILIATION_REQUIRED, disputeRepository.findById(id).orElseThrow().getStatus());
        var now = java.time.LocalDateTime.now();
        assertTrue(orderRepository.pendingRentalActions(now, now.minusDays(1)).contains(o.getId()));
        rentals.inspect(o.getId(), null);
        rentals.inspect(o.getId(), null);
        assertBalance(seller, "90000");
        assertBalance(buyer, "200000");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {35000, 200000})
    void sellerClaimRequiresIndependentApprovalAndSplitsDeposit(int damage) {
        User reviewer = userRepository.findByUsername("wallet_reviewer").orElseGet(() -> {
            var u = new User();
            u.setUsername("wallet_reviewer");
            u.setFullName("Wallet Reviewer");
            u.setEmail("wallet_reviewer@example.test");
            u.setPasswordHash("unused");
            u.setRole(Role.ADMIN);
            u.setStatus(UserStatus.ACTIVE);
            return userRepository.save(u);
        });
        boolean lost = damage == 200000;
        var o = settlementOrder(lost ? OrderStatus.RENTING : OrderStatus.COMPLETED);
        if (lost) {
            o.setDueReturnAt(java.time.LocalDateTime.now().minusDays(1));
        } else o.beginInspection();
        orderRepository.save(o);
        var before = report.summary();
        var req = new DisputeCreateRequest();
        req.setReason(lost ? DisputeReason.NOT_RETURNED : DisputeReason.DAMAGED_ITEM);
        req.setDescription("Owner reports damaged or missing item");
        var dispute = disputeService.createDispute(o.getId(), req, seller.getUsername());
        Long id = dispute.getId();
        assertEquals(buyer.getId(), dispute.getBuyerId());
        var r = new DisputeResolveRequest();
        r.setResolution(DisputeStatus.RESOLVED_PAYOUT_SELLER);
        r.setAdminNote("Verified item and receipts");
        r.lost = lost;
        r.compensation = BigDecimal.valueOf(damage);
        r.verifiedDamage = r.compensation.subtract(BigDecimal.ONE);
        assertThrows(AppException.class, () -> disputeService.propose(id, r, "wallet_admin"));
        r.verifiedDamage = r.compensation;
        disputeService.propose(id, r, "wallet_admin");
        var first = new DisputeService.Decision(1, true, "");
        assertThrows(AppException.class, () -> disputeService.decide(id, first, "wallet_admin"));
        disputeService.evidence(id, buyer.getUsername(), "Receipt", "proof-1", null);
        assertThrows(AppException.class, () -> disputeService.decide(id, first, reviewer.getUsername()));
        disputeService.propose(id, r, "wallet_admin");
        var second = new DisputeService.Decision(2, true, "");
        var resolved = disputeService.decide(id, second, reviewer.getUsername());
        assertEquals(lost ? "Bồi thường từ cọc 200.000 đ · Hoàn cọc 0 đ"
                          : "Bồi thường từ cọc 35.000 đ · Hoàn cọc 165.000 đ",
                resolved.getStatusDescription());
        assertThrows(AppException.class, () -> disputeService.decide(id, second, reviewer.getUsername()));
        assertBalance(seller, Integer.toString(90000 + damage));
        assertBalance(buyer, Integer.toString(200000 - damage));
        var after = report.summary();
        assertEquals(0, after.earnedFees().subtract(before.earnedFees()).compareTo(new BigDecimal("10000")));
        assertEquals(0, before.heldDeposits().subtract(after.heldDeposits()).compareTo(new BigDecimal("200000")));
    }

    private Order settlementOrder(OrderStatus status) {
        Product product = new Product();
        product.setTitle("Settlement integrity item");
        product.setDescription("Settlement regression");
        product.setPrice(new BigDecimal("100000.00"));
        product.setCategory(category);
        product.setOwner(seller);
        product.setStatus(ProductStatus.RENTED);
        product = productRepository.save(product);

        Order order = new Order();
        order.setOrderNumber("ORD-SETTLEMENT-" + System.nanoTime());
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setProduct(product);
        order.setPriceSnapshot(new BigDecimal("100000.00"));
        order.setDepositAmount(new BigDecimal("200000.00"));
        order.setSellerPayout(new BigDecimal("90000.00"));
        order.setPlatformFee(new BigDecimal("10000.00"));
        order.setOrderType(OrderType.RENTAL);
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setStatus(status);
        walletService.getOrCreateWallet(buyer.getId());
        walletService.getOrCreateWallet(seller.getId());
        return orderRepository.save(order);
    }

    private Long openDispute(Order order) {
        DisputeCreateRequest request = new DisputeCreateRequest();
        request.setReason(DisputeReason.EMPTY_COMPARTMENT);
        request.setDescription("Settlement integrity dispute");
        return disputeService.createDispute(order.getId(), request, buyer.getUsername()).getId();
    }

    private void resolve(Long disputeId, DisputeStatus resolution) {
        DisputeResolveRequest request = new DisputeResolveRequest();
        request.setResolution(resolution);
        disputeService.resolveDispute(disputeId, request, "wallet_admin");
    }

    private void assertBalance(User user, String amount) {
        assertEquals(0, new BigDecimal(amount).compareTo(
                walletRepository.findByUserId(user.getId()).orElseThrow().getBalance()));
    }

    private List<ErrorCode> race(Runnable first, Runnable second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            var tasks = List.of(first, second).stream().map(action -> executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                try {
                    action.run();
                    return (ErrorCode) null;
                } catch (AppException ex) {
                    return ex.getErrorCode();
                }
            })).toList();
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            return Arrays.asList(tasks.get(0).get(15, TimeUnit.SECONDS), tasks.get(1).get(15, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void openDisputeHoldsSettlementAndSellerResolutionReleasesCompletedOrder() {
        Order order = settlementOrder(OrderStatus.COMPLETED);
        Long disputeId = openDispute(order);
        walletService.creditOrderPayout(order);
        walletService.refundRentalDeposit(order);
        assertBalance(seller, "0");
        assertBalance(buyer, "0");
        assertFalse(walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_PAYOUT));
        assertFalse(walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.DEPOSIT_REFUND));

        resolve(disputeId, DisputeStatus.RESOLVED_PAYOUT_SELLER);
        assertBalance(seller, "90000");
        assertBalance(buyer, "200000");
        walletService.creditOrderPayout(order);
        walletService.refundRentalDeposit(order);
        assertBalance(seller, "90000");
        assertBalance(buyer, "200000");
    }

    @Test
    void sellerResolutionDoesNotReleaseFundsBeforeCompletion() {
        Order order = settlementOrder(OrderStatus.RENTING);
        resolve(openDispute(order), DisputeStatus.RESOLVED_PAYOUT_SELLER);
        walletService.creditOrderPayout(order);
        walletService.refundRentalDeposit(order);
        assertBalance(seller, "0");
        assertBalance(buyer, "0");

        order.setStatus(OrderStatus.COMPLETED);
        order = orderRepository.save(order);
        walletService.creditOrderPayout(order);
        walletService.refundRentalDeposit(order);
        assertBalance(seller, "90000");
        assertBalance(buyer, "200000");
    }

    @Test
    void settledDisputeRefundRequiresReconciliationAndRollsBackResolution() {
        Order order = settlementOrder(OrderStatus.COMPLETED);
        walletService.creditOrderPayout(order);
        walletService.refundRentalDeposit(order);
        Long disputeId = openDispute(order);

        AppException error = assertThrows(AppException.class,
                () -> resolve(disputeId, DisputeStatus.RESOLVED_REFUND_BUYER));
        assertEquals(ErrorCode.ORDER_REFUND_REQUIRES_RECONCILIATION, error.getErrorCode());
        assertEquals(DisputeStatus.RECONCILIATION_REQUIRED, disputeRepository.findById(disputeId).orElseThrow().getStatus());
        assertEquals(OrderStatus.COMPLETED, orderRepository.findById(order.getId()).orElseThrow().getStatus());
        assertNull(orderRepository.findById(order.getId()).orElseThrow().getRefundedAt());
        assertBalance(seller, "90000");
        assertBalance(buyer, "200000");
        assertFalse(walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_REFUND));
    }

    @Test
    void depositRefundAloneBlocksFullRefund() {
        Order order = settlementOrder(OrderStatus.COMPLETED);
        walletService.refundRentalDeposit(order);
        AppException error = assertThrows(AppException.class, () -> walletService.refundOrderPayment(order, "Test"));
        assertEquals(ErrorCode.ORDER_REFUND_REQUIRES_RECONCILIATION, error.getErrorCode());
        assertBalance(buyer, "200000");
        assertBalance(seller, "0");
    }

    @Test
    void fullRefundPreventsLaterPayoutAndDepositRefund() {
        Order order = settlementOrder(OrderStatus.COMPLETED);
        walletService.refundOrderPayment(order, "Test");
        walletService.creditOrderPayout(order);
        walletService.refundRentalDeposit(order);
        walletService.refundOrderPayment(order, "Retry");
        Order refundedOrder = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(PaymentStatus.REFUNDED, refundedOrder.getPaymentStatus());
        assertNotNull(refundedOrder.getRefundedAt());
        assertBalance(buyer, "300000");
        assertBalance(seller, "0");
        assertFalse(walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_PAYOUT));
        assertFalse(walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.DEPOSIT_REFUND));
    }

    @Test
    void concurrentPayoutAndDepositRetriesCreditOnce() throws Exception {
        Order order = settlementOrder(OrderStatus.COMPLETED);
        assertTrue(race(() -> walletService.creditOrderPayout(order),
                () -> walletService.creditOrderPayout(order)).stream().allMatch(result -> result == null));
        assertTrue(race(() -> walletService.refundRentalDeposit(order),
                () -> walletService.refundRentalDeposit(order)).stream().allMatch(result -> result == null));
        assertBalance(seller, "90000");
        assertBalance(buyer, "200000");
    }

    @Test
    void concurrentPayoutAndFullRefundCannotBothReleaseEscrow() throws Exception {
        Order order = settlementOrder(OrderStatus.COMPLETED);
        List<ErrorCode> results = race(() -> walletService.creditOrderPayout(order),
                () -> walletService.refundOrderPayment(order, "Concurrent refund"));
        assertTrue(results.stream().allMatch(result -> result == null
                || result == ErrorCode.ORDER_REFUND_REQUIRES_RECONCILIATION));
        boolean paidSeller = walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_PAYOUT);
        boolean refunded = walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_REFUND);
        assertNotEquals(paidSeller, refunded);
        assertBalance(seller, paidSeller ? "90000" : "0");
        assertBalance(buyer, refunded ? "300000" : "0");
    }

    @Test
    void concurrentDisputeCreationCreatesOnlyOneOpenDispute() throws Exception {
        Order order = settlementOrder(OrderStatus.COMPLETED);
        List<ErrorCode> results = race(() -> openDispute(order), () -> openDispute(order));
        assertEquals(1, results.stream().filter(result -> result == null).count());
        assertEquals(1, results.stream().filter(result -> result == ErrorCode.DISPUTE_ALREADY_EXISTS).count());
        assertEquals(1, disputeRepository.findByOrderIdOrderByCreatedAtDesc(order.getId()).size());
    }

    @Test
    void concurrentDisputeResolutionRefundsOnlyOnce() throws Exception {
        Order order = settlementOrder(OrderStatus.COMPLETED);
        Long disputeId = openDispute(order);
        List<ErrorCode> results = race(() -> resolve(disputeId, DisputeStatus.RESOLVED_REFUND_BUYER),
                () -> resolve(disputeId, DisputeStatus.RESOLVED_REFUND_BUYER));
        assertEquals(1, results.stream().filter(result -> result == null).count());
        assertEquals(1, results.stream().filter(result -> result == ErrorCode.DISPUTE_ALREADY_RESOLVED).count());
        assertBalance(buyer, "300000");
        assertBalance(seller, "0");
        assertEquals(1, walletTransactionRepository.findAll().stream()
                .filter(tx -> order.getId().equals(tx.getOrderId()) && tx.getType() == TransactionType.ORDER_REFUND).count());
    }

    @Test
    void testUnpaidOrderCompletionSkipsPayout() {
        Product prod = new Product();
        prod.setTitle("Unpaid Payout Guard Test Item");
        prod.setDescription("Description");
        prod.setPrice(new BigDecimal("75000.00"));
        prod.setCategory(category);
        prod.setOwner(seller);
        prod.setStatus(ProductStatus.ACTIVE);
        prod = productRepository.save(prod);

        Order order = new Order();
        order.setOrderNumber("ORD-UNPAID-GUARD-" + System.nanoTime());
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setProduct(prod);
        order.setPriceSnapshot(new BigDecimal("75000.00"));
        order.setSellerPayout(new BigDecimal("70000.00"));
        order.setStatus(OrderStatus.COMPLETED);
        order.setPaymentStatus(PaymentStatus.UNPAID);
        order = orderRepository.save(order);

        BigDecimal beforeBalance = walletRepository.findByUserId(seller.getId())
                .map(Wallet::getBalance).orElse(BigDecimal.ZERO);

        // Call creditOrderPayout on unpaid order
        walletService.creditOrderPayout(order);

        // Verify seller wallet was NOT credited
        Wallet sellerWallet = walletRepository.findByUserId(seller.getId()).orElseThrow();
        assertEquals(0, beforeBalance.compareTo(sellerWallet.getBalance()));
        assertFalse(walletTransactionRepository.existsByOrderIdAndType(order.getId(), TransactionType.ORDER_PAYOUT));
    }
}
