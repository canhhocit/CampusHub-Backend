package com.campushub.modules.order.controller;

import com.campushub.modules.order.service.RentalSettlement;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class RentalInspectionController {
    private final RentalSettlement settlement;

    public RentalInspectionController(RentalSettlement settlement) {
        this.settlement = settlement;
    }

    @PostMapping("/api/v1/orders/{id}/confirm-return-condition")
    @org.springframework.security.access.prepost.PreAuthorize("isAuthenticated()")
    public void confirm(@PathVariable Long id, Authentication auth) {
        settlement.inspect(id, auth.getName());
    }
}
