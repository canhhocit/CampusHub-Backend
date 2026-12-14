package com.campushub.modules.locker.controller;

import com.campushub.modules.locker.dto.*;
import com.campushub.modules.locker.entity.LockerStatus;
import com.campushub.modules.locker.service.KioskService;
import com.campushub.modules.locker.service.LockerService;
import com.campushub.modules.locker.service.LockerTelemetryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/kiosk")
@Tag(name = "Kiosk", description = "Mô phỏng màn hình cảm ứng Smart Locker (IoT Touchscreen Kiosk)")
public class KioskController {

    private final KioskService kioskService;
    private final LockerService lockerService;
    private final LockerTelemetryService lockerTelemetryService;

    public KioskController(KioskService kioskService, LockerService lockerService, LockerTelemetryService lockerTelemetryService) {
        this.kioskService = kioskService;
        this.lockerService = lockerService;
        this.lockerTelemetryService = lockerTelemetryService;
    }

    @GetMapping("/lockers")
    @Operation(summary = "Lấy danh sách các trạm tủ Locker đang hoạt động")
    public ResponseEntity<Page<LockerResponse>> getActiveLockers() {
        Page<LockerResponse> lockers = lockerService.getLockers(LockerStatus.ACTIVE, null, PageRequest.of(0, 50, Sort.by("code").ascending()));
        return ResponseEntity.ok(lockers);
    }

    @GetMapping("/lockers/{lockerId}/status")
    @Operation(summary = "Lấy trạng thái trực quan các ngăn trong tủ đồ để hiển thị lên màn hình Kiosk")
    public ResponseEntity<LockerDetailResponse> getLockerKioskStatus(@PathVariable Long lockerId) {
        return ResponseEntity.ok(lockerService.getLocker(lockerId));
    }

    @GetMapping("/lockers/{lockerId}/compartments")
    @Operation(summary = "Lấy danh sách ngăn tủ đồ")
    public ResponseEntity<List<CompartmentResponse>> getCompartments(@PathVariable Long lockerId) {
        return ResponseEntity.ok(lockerService.getCompartments(lockerId));
    }

    @PostMapping("/lockers/{lockerId}/pickup")
    @Operation(summary = "Nhập mã PIN 6 số tại màn hình Kiosk để mở ngăn nhận đồ (1 bước)")
    public ResponseEntity<KioskActionResponse> pickupByPin(
            @PathVariable Long lockerId,
            @Valid @RequestBody KioskPickupRequest request,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(kioskService.processPickupByPin(lockerId, request, extractClientIp(httpRequest)));
    }

    @PostMapping("/lockers/{lockerId}/deposit")
    @Operation(summary = "Nhập mã đơn hàng tại màn hình Kiosk để mở ngăn gửi hoặc trả đồ thuê (1 bước)")
    public ResponseEntity<KioskActionResponse> depositByOrderNumber(
            @PathVariable Long lockerId,
            @Valid @RequestBody KioskDepositRequest request,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(kioskService.processDepositByOrderNumber(lockerId, request, extractClientIp(httpRequest)));
    }

    @PostMapping("/lockers/{lockerId}/sessions/pickup")
    @Operation(summary = "Pha 1: Xác thực mã PIN 6 số và mở chốt ngăn tủ (chưa chốt đơn)")
    public ResponseEntity<KioskActionResponse> openPickupSession(
            @PathVariable Long lockerId,
            @Valid @RequestBody KioskPickupRequest request,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(kioskService.openPickupSession(lockerId, request, extractClientIp(httpRequest)));
    }

    @PostMapping("/lockers/{lockerId}/sessions/deposit")
    @Operation(summary = "Pha 1: Xác thực mã đơn gửi/trả đồ và mở chốt ngăn tủ (chưa chốt đơn)")
    public ResponseEntity<KioskActionResponse> openDepositSession(
            @PathVariable Long lockerId,
            @Valid @RequestBody KioskDepositRequest request,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(kioskService.openDepositSession(lockerId, request, extractClientIp(httpRequest)));
    }

    @PostMapping("/lockers/{lockerId}/sessions/{sessionToken}/confirm")
    @Operation(summary = "Pha 2: Xác nhận cảm biến vật thể & đóng cửa tủ để hoàn tất giao dịch")
    public ResponseEntity<KioskActionResponse> confirmSession(
            @PathVariable Long lockerId,
            @PathVariable String sessionToken,
            @RequestBody(required = false) KioskSessionConfirmRequest request
    ) {
        return ResponseEntity.ok(kioskService.confirmSession(lockerId, sessionToken, request));
    }

    @PostMapping("/lockers/{lockerId}/sessions/{sessionToken}/reopen")
    @Operation(summary = "Mở lại chốt ngăn tủ trong phiên đang mở (trường hợp quên lấy/bỏ sót đồ)")
    public ResponseEntity<KioskActionResponse> reopenSession(
            @PathVariable Long lockerId,
            @PathVariable String sessionToken
    ) {
        return ResponseEntity.ok(kioskService.reopenSession(lockerId, sessionToken));
    }

    @PostMapping("/lockers/{lockerId}/sessions/{sessionToken}/cancel")
    @Operation(summary = "Hủy phiên mở tủ an toàn mà không làm thay đổi trạng thái đơn hàng")
    public ResponseEntity<KioskActionResponse> cancelSession(
            @PathVariable Long lockerId,
            @PathVariable String sessionToken
    ) {
        return ResponseEntity.ok(kioskService.cancelSession(lockerId, sessionToken));
    }

    @GetMapping("/lockers/{lockerId}/device/commands")
    @Operation(summary = "Thiết bị phần cứng ESP32 polling nhận lệnh mở/hủy ngăn từ Webapp")
    public ResponseEntity<KioskDeviceCommandResponse> pollDeviceCommand(@PathVariable Long lockerId) {
        return ResponseEntity.ok(kioskService.pollDeviceCommand(lockerId));
    }

    @GetMapping("/lockers/{lockerId}/sessions/{sessionToken}/status")
    @Operation(summary = "Kiểm tra trạng thái phiên mở tủ (để Webapp đồng bộ khi phần cứng xác nhận)")
    public ResponseEntity<KioskSessionStatusResponse> getSessionStatus(
            @PathVariable Long lockerId,
            @PathVariable String sessionToken
    ) {
        return ResponseEntity.ok(kioskService.getSessionStatus(lockerId, sessionToken));
    }

    @PostMapping("/lockers/{lockerId}/events/sync")
    @Operation(summary = "HTTP fallback đồng bộ sự kiện tamper hoặc offline NVS từ ESP32")
    public ResponseEntity<java.util.Map<String, Object>> syncDeviceEvents(
            @PathVariable Long lockerId,
            @RequestBody List<LockerEventSyncRequest> events
    ) {
        int processed = 0;
        int duplicates = 0;
        if (events != null) {
            for (LockerEventSyncRequest event : events) {
                String status = lockerTelemetryService.handleEvent(lockerId, event);
                if ("PROCESSED".equals(status)) processed++;
                else if ("DUPLICATE_IGNORED".equals(status)) duplicates++;
            }
        }
        return ResponseEntity.ok(java.util.Map.of("processed", processed, "duplicates", duplicates));
    }

    private String extractClientIp(HttpServletRequest request) {
        if (request == null) return null;
        String xf = request.getHeader("X-Forwarded-For");
        if (xf != null && !xf.isBlank()) {
            return xf.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
