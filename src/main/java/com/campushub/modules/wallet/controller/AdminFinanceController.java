package com.campushub.modules.wallet.controller;

import com.campushub.modules.wallet.service.FinanceReport;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import com.campushub.modules.wallet.service.TreasuryService;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('ADMIN')")
public class AdminFinanceController {
    private final FinanceReport report;

    private final TreasuryService treasury;

    public AdminFinanceController(FinanceReport report, TreasuryService treasury) {
        this.treasury = treasury;
        this.report = report;
    }

    @GetMapping("/api/v1/admin/finance/entries")
    public java.util.List<java.util.Map<String,Object>> entries(@RequestParam(defaultValue="0") int page,
                                                               @RequestParam(required=false) Long orderId) {
        return treasury.entries(page, orderId);
    }

    @GetMapping("/api/v1/admin/finance/treasury")
    public TreasuryService.Limits treasury(Authentication auth) {
        return treasury.limits(auth.getName());
    }

    @GetMapping("/api/v1/admin/finance/treasury/{ticket}")
    public java.util.List<TreasuryService.Event> audit(@PathVariable String ticket) {
        return treasury.audit(ticket);
    }

    @PostMapping("/api/v1/admin/finance/treasury")
    public TreasuryService.Event submit(@RequestBody TreasuryService.Command command,
            @RequestHeader("Idempotency-Key") String key, Authentication auth) {
        return treasury.submit(command, key, auth.getName());
    }

    @GetMapping("/api/v1/admin/finance/summary")
    public FinanceReport.Summary summary() {
        return report.summary();
    }
}
