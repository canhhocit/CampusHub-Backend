package com.campushub.modules.locker.service;

import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.infrastructure.redis.RedisResilientService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Protects Smart Locker Kiosk terminals from PIN brute-force and spam attacks
 * without locking out unrelated users sharing the same physical locker station.
 */
@Service
public class KioskRateLimitService {

    private static final Logger log = LoggerFactory.getLogger(KioskRateLimitService.class);

    private static final String KEY_PREFIX_LOCKER_CLIENT = "kiosk:ratelimit:failed:locker-client:";
    private static final String KEY_PREFIX_IP = "kiosk:ratelimit:failed:ip:";

    private final RedisResilientService redisService;
    private final int maxFailedAttempts;
    private final int lockoutDurationMinutes;

    public KioskRateLimitService(
            RedisResilientService redisService,
            @Value("${app.kiosk.max-failed-attempts:5}") int maxFailedAttempts,
            @Value("${app.kiosk.lockout-duration-minutes:10}") int lockoutDurationMinutes) {
        this.redisService = redisService;
        this.maxFailedAttempts = maxFailedAttempts;
        this.lockoutDurationMinutes = lockoutDurationMinutes;
    }

    public void checkRateLimit(Long lockerId, String clientIp) {
        String lockerScopeKey = buildLockerScopeKey(lockerId, clientIp);
        if (lockerScopeKey != null) {
            String attemptsStr = redisService.get(lockerScopeKey);
            if (attemptsStr != null) {
                try {
                    int attempts = Integer.parseInt(attemptsStr);
                    if (attempts >= maxFailedAttempts) {
                        log.warn("Kiosk client rate-limited on locker #{} ({} failed attempts >= max {})",
                                lockerId, attempts, maxFailedAttempts);
                        throw new AppException(ErrorCode.KIOSK_RATE_LIMIT_EXCEEDED,
                                String.format(
                                        "Bạn đã nhập sai mã PIN quá %d lần. Phiên thử tại trạm tủ tạm khóa trong %d phút để bảo vệ tài sản.",
                                        maxFailedAttempts, lockoutDurationMinutes));
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }

        if (clientIp != null && !clientIp.isBlank()) {
            String ipKey = KEY_PREFIX_IP + clientIp.trim();
            String ipAttemptsStr = redisService.get(ipKey);
            if (ipAttemptsStr != null) {
                try {
                    int attempts = Integer.parseInt(ipAttemptsStr);
                    if (attempts >= maxFailedAttempts) {
                        log.warn("Client IP {} is rate-limited at kiosk ({} failed attempts >= max {})",
                                clientIp, attempts, maxFailedAttempts);
                        throw new AppException(ErrorCode.KIOSK_RATE_LIMIT_EXCEEDED,
                                String.format(
                                        "Địa chỉ mạng của bạn đã nhập sai mã PIN quá %d lần. Vui lòng thử lại sau %d phút.",
                                        maxFailedAttempts, lockoutDurationMinutes));
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
    }

    public void recordFailedAttempt(Long lockerId, String clientIp) {
        Duration ttl = Duration.ofMinutes(lockoutDurationMinutes);
        String lockerScopeKey = buildLockerScopeKey(lockerId, clientIp);
        if (lockerScopeKey != null) {
            long attempts = redisService.increment(lockerScopeKey, ttl);
            log.warn("Recorded failed PIN attempt #{} for locker scope {}", attempts, lockerScopeKey);
        }
        if (clientIp != null && !clientIp.isBlank()) {
            long ipAttempts = redisService.increment(KEY_PREFIX_IP + clientIp.trim(), ttl);
            log.warn("Recorded failed PIN attempt #{} for IP {}", ipAttempts, clientIp);
        }
    }

    public void resetFailedAttempts(Long lockerId, String clientIp) {
        String lockerScopeKey = buildLockerScopeKey(lockerId, clientIp);
        if (lockerScopeKey != null) {
            redisService.delete(lockerScopeKey);
        }
        if (clientIp != null && !clientIp.isBlank()) {
            redisService.delete(KEY_PREFIX_IP + clientIp.trim());
        }
    }

    private String buildLockerScopeKey(Long lockerId, String clientIp) {
        if (lockerId == null)
            return null;
        String normalizedIp = (clientIp != null && !clientIp.isBlank()) ? clientIp.trim() : "local";
        return KEY_PREFIX_LOCKER_CLIENT + lockerId + ":" + normalizedIp;
    }

    public int getMaxFailedAttempts() {
        return maxFailedAttempts;
    }

    public int getLockoutDurationMinutes() {
        return lockoutDurationMinutes;
    }
}
