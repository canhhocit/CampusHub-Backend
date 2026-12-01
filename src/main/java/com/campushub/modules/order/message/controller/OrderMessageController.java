package com.campushub.modules.order.message.controller;

import com.campushub.modules.order.message.dto.CreateOrderMessageRequest;
import com.campushub.modules.order.message.dto.MarkOrderMessagesReadRequest;
import com.campushub.modules.order.message.dto.OrderMessageResponse;
import com.campushub.modules.order.message.service.OrderMessageService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/orders/{orderId}/messages")
public class OrderMessageController {
    private final OrderMessageService messageService;

    public OrderMessageController(OrderMessageService messageService) { this.messageService = messageService; }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<OrderMessageResponse>> list(@PathVariable Long orderId,
            @RequestParam(required = false) Long before,
            @RequestParam(defaultValue = "30") int size,
            Authentication authentication) {
        if (size < 1 || size > 50) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "size must be between 1 and 50");
        }
        return ResponseEntity.ok(messageService.list(orderId, before, size, authentication.getName()));
    }

    @PostMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<OrderMessageResponse> send(@PathVariable Long orderId,
            @Valid @RequestBody CreateOrderMessageRequest request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(messageService.send(orderId, request, authentication.getName()));
    }

    @PatchMapping("/read")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> markRead(@PathVariable Long orderId,
            @Valid @RequestBody MarkOrderMessagesReadRequest request, Authentication authentication) {
        messageService.markRead(orderId, request.throughMessageId(), authentication.getName());
        return ResponseEntity.noContent().build();
    }
}
