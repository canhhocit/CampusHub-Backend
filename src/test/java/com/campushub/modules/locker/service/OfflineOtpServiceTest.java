package com.campushub.modules.locker.service;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.common.security.AesEncryptionService;
import com.campushub.modules.audit.service.AuditService;
import com.campushub.modules.locker.dto.DeviceSecretRotateResponse;
import com.campushub.modules.locker.dto.OfflineOtpResponse;
import com.campushub.modules.locker.entity.Compartment;
import com.campushub.modules.locker.entity.Locker;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OfflineOtpServiceTest {

    private static final String TEST_SECRET_HEX =
            "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private LockerRepository lockerRepository;
    @Mock
    private AuditService auditService;

    private AesEncryptionService aesEncryptionService;
    private OfflineOtpService offlineOtpService;

    @BeforeEach
    void setUp() {
        aesEncryptionService = new AesEncryptionService("0123456789abcdef0123456789abcdef");
        offlineOtpService = new OfflineOtpService(orderRepository, lockerRepository, aesEncryptionService, auditService);
    }

    @Test
    void fixedVectorMatchesDeterministicEightDigitCodeAndVerifies() {
        byte[] secretBytes = HexFormat.of().parseHex(TEST_SECRET_HEX);
        long epochSec = 1734150000L; // step = 9634166
        long step = Math.floorDiv(epochSec, OfflineOtpService.STEP_SECONDS);
        assertEquals(9634166L, step);

        String otp6 = offlineOtpService.computeOtp6(secretBytes, 1L, 2, 2, step);
        assertEquals(6, otp6.length());
        assertTrue(otp6.chars().allMatch(Character::isDigit));

        String fullCode = "22" + otp6;

        Locker locker = new Locker();
        setId(locker, 1L);
        locker.setDeviceSecretEncrypted(aesEncryptionService.encrypt(TEST_SECRET_HEX));

        assertTrue(offlineOtpService.verifyCode(locker, fullCode, Instant.ofEpochSecond(epochSec)));
    }

    @Test
    void verifyCodeAcceptsAdjacentWindowAndRejectsOutsideWindow() {
        byte[] secretBytes = HexFormat.of().parseHex(TEST_SECRET_HEX);
        long baseEpoch = 1734150000L;
        long baseStep = Math.floorDiv(baseEpoch, OfflineOtpService.STEP_SECONDS);

        Locker locker = new Locker();
        setId(locker, 1L);
        locker.setDeviceSecretEncrypted(aesEncryptionService.encrypt(TEST_SECRET_HEX));

        String prevStepCode = "11" + offlineOtpService.computeOtp6(secretBytes, 1L, 1, 1, baseStep - 1);
        String nextStepCode = "11" + offlineOtpService.computeOtp6(secretBytes, 1L, 1, 1, baseStep + 1);
        String tooOldCode = "11" + offlineOtpService.computeOtp6(secretBytes, 1L, 1, 1, baseStep - 2);
        String tooFutureCode = "11" + offlineOtpService.computeOtp6(secretBytes, 1L, 1, 1, baseStep + 2);

        Instant now = Instant.ofEpochSecond(baseEpoch);
        assertTrue(offlineOtpService.verifyCode(locker, prevStepCode, now));
        assertTrue(offlineOtpService.verifyCode(locker, nextStepCode, now));
        assertFalse(offlineOtpService.verifyCode(locker, tooOldCode, now));
        assertFalse(offlineOtpService.verifyCode(locker, tooFutureCode, now));
    }

    @Test
    void generateOrderOfflineOtpFailsWithoutSecretOrUnauthorizedUser() {
        User buyer = new User();
        buyer.setUsername("buyer1");
        User seller = new User();
        seller.setUsername("seller1");

        Locker locker = new Locker();
        setId(locker, 1L);
        locker.setCode("L01");
        // No deviceSecretEncrypted

        Compartment comp = new Compartment();
        setId(comp, 10L);
        comp.setCode("A2");
        comp.setLocker(locker);

        Order order = new Order();
        setId(order, 55L);
        order.setBuyer(buyer);
        order.setSeller(seller);
        order.setLocker(locker);
        order.setCompartment(comp);
        order.setStatus(OrderStatus.READY_FOR_PICKUP);

        when(orderRepository.findById(55L)).thenReturn(Optional.of(order));

        AppException unauthEx = assertThrows(AppException.class,
                () -> offlineOtpService.generateOrderOfflineOtp(55L, "stranger", Instant.now()));
        assertEquals(ErrorCode.UNAUTHORIZED_ACTION, unauthEx.getErrorCode());

        AppException noSecretEx = assertThrows(AppException.class,
                () -> offlineOtpService.generateOrderOfflineOtp(55L, "buyer1", Instant.now()));
        assertEquals(ErrorCode.LOCKER_DEVICE_SECRET_NOT_CONFIGURED, noSecretEx.getErrorCode());

        // Now configure secret and verify happy path
        locker.setDeviceSecretEncrypted(aesEncryptionService.encrypt(TEST_SECRET_HEX));
        OfflineOtpResponse response = offlineOtpService.generateOrderOfflineOtp(55L, "buyer1", Instant.ofEpochSecond(1734150000L));
        assertEquals(8, response.getCode().length());
        assertTrue(response.getCode().startsWith("22"));
        assertEquals("A2", response.getCompartmentCode());
        assertEquals("BUYER_PICKUP", response.getActionType());
        assertTrue(response.getTtlSeconds() > 0 && response.getTtlSeconds() <= 180);
    }

    @Test
    void rotateDeviceSecretStoresEncryptedValueAndReturnsHexOnce() {
        Locker locker = new Locker();
        setId(locker, 1L);
        locker.setCode("L01");

        when(lockerRepository.findById(1L)).thenReturn(Optional.of(locker));
        when(lockerRepository.save(any(Locker.class))).thenAnswer(inv -> inv.getArgument(0));

        DeviceSecretRotateResponse response = offlineOtpService.rotateDeviceSecret(1L, "admin");
        assertNotNull(response.getDeviceSecretHex());
        assertEquals(64, response.getDeviceSecretHex().length());
        assertNotNull(locker.getDeviceSecretEncrypted());
        assertNotEquals(response.getDeviceSecretHex(), locker.getDeviceSecretEncrypted());
        assertEquals(response.getDeviceSecretHex(), aesEncryptionService.decrypt(locker.getDeviceSecretEncrypted()));
    }

    private static void setId(Object entity, Long id) {
        try {
            var field = entity.getClass().getSuperclass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
