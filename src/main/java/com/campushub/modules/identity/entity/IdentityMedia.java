package com.campushub.modules.identity.entity;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "identity_media")
public class IdentityMedia {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "content_type", nullable = false, length = 32)
    private String contentType;

    @Column(nullable = false, columnDefinition = "bytea")
    private byte[] payload;

    protected IdentityMedia() {}

    public IdentityMedia(String contentType, byte[] payload) {
        this.contentType = contentType;
        this.payload = payload;
    }

    public UUID getId() { return id; }
    public String getContentType() { return contentType; }
    public byte[] getPayload() { return payload; }
}
