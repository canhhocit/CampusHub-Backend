package com.campushub.modules.marketplace.controller;

import com.campushub.modules.marketplace.dto.ProductOfferCounterRequest;
import com.campushub.modules.marketplace.dto.ProductOfferCreateRequest;
import com.campushub.modules.marketplace.dto.ProductOfferResponse;
import com.campushub.modules.marketplace.service.ProductOfferService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/offers")
public class ProductOfferController {
    private final ProductOfferService offerService;

    public ProductOfferController(ProductOfferService offerService) {
        this.offerService = offerService;
    }

    @PostMapping("/products/{productId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ProductOfferResponse> create(@PathVariable Long productId,
                                                       @Valid @RequestBody ProductOfferCreateRequest request,
                                                       Authentication authentication) {
        return new ResponseEntity<>(offerService.create(productId, request, authentication.getName()), HttpStatus.CREATED);
    }

    @GetMapping("/mine")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Page<ProductOfferResponse>> mine(@RequestParam(defaultValue = "0") int page,
                                                            @RequestParam(defaultValue = "20") int size,
                                                            Authentication authentication) {
        size = Math.min(size, 50);
        Pageable pageable = com.campushub.common.model.PageRequests.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return ResponseEntity.ok(offerService.mine(authentication.getName(), pageable));
    }

    @GetMapping("/received")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Page<ProductOfferResponse>> received(@RequestParam(defaultValue = "0") int page,
                                                                @RequestParam(defaultValue = "20") int size,
                                                                Authentication authentication) {
        size = Math.min(size, 50);
        Pageable pageable = com.campushub.common.model.PageRequests.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return ResponseEntity.ok(offerService.received(authentication.getName(), pageable));
    }

    @PostMapping("/{id}/counter")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ProductOfferResponse> counter(@PathVariable Long id,
                                                         @Valid @RequestBody ProductOfferCounterRequest request,
                                                         Authentication authentication) {
        return ResponseEntity.ok(offerService.counter(id, request, authentication.getName()));
    }

    @PostMapping("/{id}/accept")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ProductOfferResponse> accept(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(offerService.accept(id, authentication.getName()));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ProductOfferResponse> reject(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(offerService.reject(id, authentication.getName()));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ProductOfferResponse> cancel(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(offerService.cancel(id, authentication.getName()));
    }
}
