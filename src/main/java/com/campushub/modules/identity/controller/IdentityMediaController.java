package com.campushub.modules.identity.controller;

import com.campushub.modules.identity.repository.IdentityMediaRepository;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/identity-media")
@PreAuthorize("hasRole('ADMIN')")
public class IdentityMediaController {
    private final IdentityMediaRepository media;

    public IdentityMediaController(IdentityMediaRepository media) {
        this.media = media;
    }

    @GetMapping("/{id}")
    public ResponseEntity<byte[]> read(@PathVariable UUID id) {
        return media.findById(id)
                .map(image -> ResponseEntity.ok()
                        .cacheControl(CacheControl.noStore())
                        .header("X-Content-Type-Options", "nosniff")
                        .contentType(MediaType.parseMediaType(image.getContentType()))
                        .body(image.getPayload()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
