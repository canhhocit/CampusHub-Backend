package com.campushub.modules.dispute.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "dispute_notes", uniqueConstraints = @UniqueConstraint(columnNames = {"dispute_id","author","request_key"}))
public class DisputeNote {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(name="dispute_id")
    public Long disputeId;
    public String author;
    @Column(columnDefinition = "text")
    public String body;
    public Instant recordedAt = Instant.now();
    @com.fasterxml.jackson.annotation.JsonIgnore
    public byte[] image;
    public String mediaType;
    @Column(name="request_key")
    public String requestKey;
}
