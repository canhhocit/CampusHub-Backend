package com.campushub.modules.dispute.controller;

import com.campushub.modules.dispute.service.DisputeService;
import com.campushub.modules.dispute.entity.DisputeNote;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;

@RestController
@RequestMapping("/api/v1/disputes/{id}/evidence")
@org.springframework.security.access.prepost.PreAuthorize("isAuthenticated()")
public class EvidenceController {
    private final DisputeService service;

    public EvidenceController(DisputeService service) { this.service = service; }

    @GetMapping
    public java.util.List<DisputeNote> notes(@PathVariable Long id, Authentication auth) {
        return service.history(id, auth.getName());
    }

    @GetMapping("/{noteId}")
    public ResponseEntity<byte[]> image(@PathVariable Long id, @PathVariable Long noteId, Authentication auth) {
        var n = service.image(id, noteId, auth.getName());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(n.mediaType))
                .header("X-Content-Type-Options","nosniff").body(n.image);
    }

    @PostMapping
    public DisputeNote submit(@PathVariable Long id, @RequestParam String body,
            @RequestHeader("Idempotency-Key") String key,
            @RequestParam(required=false) org.springframework.web.multipart.MultipartFile image,
            Authentication auth) throws java.io.IOException {
        if (image != null && image.getSize() > 3_000_000) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        return service.evidence(id, auth.getName(), body, key, image == null ? null : image.getBytes());
    }
}
