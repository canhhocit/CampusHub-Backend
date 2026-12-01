package com.campushub.modules.marketplace.controller;

import com.campushub.modules.marketplace.dto.SavedSearchAlertsRequest;
import com.campushub.modules.marketplace.dto.SavedSearchRequest;
import com.campushub.modules.marketplace.dto.SavedSearchResponse;
import com.campushub.modules.marketplace.service.SavedSearchService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/saved-searches")
@PreAuthorize("isAuthenticated()")
public class SavedSearchController {
    private final SavedSearchService savedSearchService;

    public SavedSearchController(SavedSearchService savedSearchService) {
        this.savedSearchService = savedSearchService;
    }

    @GetMapping
    public List<SavedSearchResponse> getMine(Authentication authentication) {
        return savedSearchService.getMine(authentication.getName());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SavedSearchResponse create(@Valid @RequestBody SavedSearchRequest request, Authentication authentication) {
        return savedSearchService.create(request, authentication.getName());
    }

    @PatchMapping("/{id}/alerts")
    public SavedSearchResponse setAlerts(@PathVariable Long id, @Valid @RequestBody SavedSearchAlertsRequest request,
                                         Authentication authentication) {
        return savedSearchService.setAlerts(id, request.alertsEnabled(), authentication.getName());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id, Authentication authentication) {
        savedSearchService.delete(id, authentication.getName());
    }
}
