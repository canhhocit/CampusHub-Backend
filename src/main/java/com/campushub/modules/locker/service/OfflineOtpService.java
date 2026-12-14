package com.campushub.modules.locker.service;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.common.security.AesEncryptionService;
import com.campushub.modules.audit.entity.AuditAction;
import com.campushub.modules.audit.entity.AuditEntityType;
import com.campushub.modules.audit.service.AuditService;
import com.campushub.modules.locker.dto.DeviceSecretRotateResponse;
import com.campushub.modules.locker.dto.OfflineOtpResponse;
import com.campushub.modules.locker.entity.Compartment;
import com.campushub.modules.locker.entity.Locker;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.order.entity.Order;
import com.campushub.modules.order.entity.OrderStatus;
import com.campushub.modules.order.repository.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HexFormat;

@Service
public class OfflineOtpService {

    public static final long STEP_SECONDS = 180L;
    private static final String HMAC_ALGO = "HmacSHA256";

    private final OrderRepository orderRepository;
    private final LockerRepository lockerRepository;
    private final AesEncryptionService aesEncryptionService;
    private final AuditService auditService;
    private final SecureRandom secureRandom = new SecureRandom();

    public OfflineOtpService(OrderRepository orderRepository,
                             LockerRepository lockerRepository,
                             AesEncryptionService aesEncryptionService,
                             AuditService auditService) {
        this.orderRepository = orderRepository;
        this.lockerRepository = lockerRepository;
        this.aesEncryptionService = aesEncryptionService;
        this.auditService = auditService;
    }

    @Transactional
    public OfflineOtpResponse generateOrderOfflineOtp(Long orderId, String username, Instant now) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));

        boolean isBuyer = order.getBuyer() != null && order.getBuyer().getUsername().equals(username);
        boolean isSeller = order.getSeller() != null && order.getSeller().getUsername().equals(username);
        if (!isBuyer && !isSeller) {
            throw new AppException(ErrorCode.UNAUTHORIZED_ACTION);
        }

        int actionCode;
        String actionType;
        Compartment targetCompartment;
        OrderStatus status = order.getStatus();

        if (status == OrderStatus.AWAITING_DEPOSIT && isSeller) {
            actionCode = 1;
            actionType = "SELLER_DEPOSIT";
            targetCompartment = order.getCompartment();
        } else if (status == OrderStatus.READY_FOR_PICKUP && isBuyer) {
            actionCode = 2;
            actionType = "BUYER_PICKUP";
            targetCompartment = order.getCompartment();
        } else if (status == OrderStatus.AWAITING_RETURN_DEPOSIT && isBuyer) {
            actionCode = 3;
            actionType = "RETURN_DEPOSIT";
            targetCompartment = order.getReturnCompartment();
        } else if (status == OrderStatus.READY_FOR_RETURN_PICKUP && isSeller) {
            actionCode = 2;
            actionType = "RETURN_PICKUP";
            targetCompartment = order.getReturnCompartment();
        } else {
            throw new AppException(ErrorCode.INVALID_ORDER_STATUS);
        }

        Locker locker = (targetCompartment != null && targetCompartment.getLocker() != null)
                ? targetCompartment.getLocker()
                : order.getLocker();
        if (locker == null || targetCompartment == null) {
            throw new AppException(ErrorCode.LOCKER_NOT_FOUND);
        }

        String secretHex = aesEncryptionService.decrypt(locker.getDeviceSecretEncrypted());
        if (secretHex == null || secretHex.isBlank()) {
            throw new AppException(ErrorCode.LOCKER_DEVICE_SECRET_NOT_CONFIGURED);
        }

        byte[] secretBytes = HexFormat.of().parseHex(secretHex.trim());
        int compartmentIndex = resolveCompartmentIndex(targetCompartment.getCode());
        long epochSec = now.getEpochSecond();
        long step = Math.floorDiv(epochSec, STEP_SECONDS);

        String otp6 = computeOtp6(secretBytes, locker.getId(), compartmentIndex, actionCode, step);
        String code = String.valueOf(compartmentIndex) + actionCode + otp6;

        long windowEndEpoch = (step + 1) * STEP_SECONDS;
        long ttlSeconds = Math.max(1L, windowEndEpoch - epochSec);
        Instant expiresAt = Instant.ofEpochSecond(windowEndEpoch);

        auditService.log(
                AuditAction.ORDER_PICKUP,
                AuditEntityType.ORDER,
                order.getId(),
                "Generated offline TOTP for locker " + locker.getCode()
                        + " compartment " + targetCompartment.getCode() + " action " + actionType
        );

        return new OfflineOtpResponse(code, targetCompartment.getCode(), actionType, expiresAt, ttlSeconds);
    }

    public boolean verifyCode(Locker locker, String code8Digits, Instant now) {
        if (locker == null || code8Digits == null || !code8Digits.matches("\\d{8}")) {
            return false;
        }
        String secretHex = aesEncryptionService.decrypt(locker.getDeviceSecretEncrypted());
        if (secretHex == null || secretHex.isBlank()) {
            return false;
        }
        byte[] secretBytes = HexFormat.of().parseHex(secretHex.trim());
        int compartmentIndex = code8Digits.charAt(0) - '0';
        int actionCode = code8Digits.charAt(1) - '0';
        if (compartmentIndex < 1 || compartmentIndex > 9 || actionCode < 1 || actionCode > 3) {
            return false;
        }
        String providedOtp6 = code8Digits.substring(2);
        long currentStep = Math.floorDiv(now.getEpochSecond(), STEP_SECONDS);

        for (long offset = -1; offset <= 1; offset++) {
            String expectedOtp6 = computeOtp6(secretBytes, locker.getId(), compartmentIndex, actionCode, currentStep + offset);
            if (MessageDigest.isEqual(
                    expectedOtp6.getBytes(StandardCharsets.UTF_8),
                    providedOtp6.getBytes(StandardCharsets.UTF_8))) {
                return true;
            }
        }
        return false;
    }

    public String computeOtp6(byte[] secretBytes, long lockerId, int compartmentIndex, int actionCode, long step) {
        try {
            String payload = lockerId + ":" + compartmentIndex + ":" + actionCode + ":" + step;
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALGO));
            byte[] hmac = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));

            int offset = hmac[hmac.length - 1] & 0x0F;
            int binary = ((hmac[offset] & 0x7F) << 24)
                    | ((hmac[offset + 1] & 0xFF) << 16)
                    | ((hmac[offset + 2] & 0xFF) << 8)
                    | (hmac[offset + 3] & 0xFF);
            int otp = binary % 1_000_000;
            return String.format("%06d", otp);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 OTP", e);
        }
    }

    @Transactional
    public DeviceSecretRotateResponse rotateDeviceSecret(Long lockerId, String adminUsername) {
        Locker locker = lockerRepository.findById(lockerId)
                .orElseThrow(() -> new AppException(ErrorCode.LOCKER_NOT_FOUND));

        byte[] rawSecret = new byte[32];
        secureRandom.nextBytes(rawSecret);
        String secretHex = HexFormat.of().formatHex(rawSecret);

        locker.setDeviceSecretEncrypted(aesEncryptionService.encrypt(secretHex));
        lockerRepository.save(locker);

        auditService.log(
                AuditAction.LOCKER_UPDATE,
                AuditEntityType.LOCKER,
                locker.getId(),
                "Rotated MQTT/Offline TOTP device secret by " + adminUsername
        );

        return new DeviceSecretRotateResponse(locker.getId(), locker.getCode(), secretHex, LocalDateTime.now());
    }

    static int resolveCompartmentIndex(String code) {
        if (code != null) {
            for (int i = code.length() - 1; i >= 0; i--) {
                char c = code.charAt(i);
                if (Character.isDigit(c)) {
                    int idx = c - '0';
                    if (idx >= 1 && idx <= 9) {
                        return idx;
                    }
                    break;
                }
            }
        }
        return 1;
    }
}
