package com.istlgroup.istl_group_crm_backend.entity;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.persistence.*;
import lombok.Data;

/**
 * A CRM user configured as an authorised signatory for Purchase Orders (all Groups/Sub-Groups).
 * The signature image is stored in the row and only ever served through the permission-checked
 * {@code /authorized-signatories/{id}/signature} endpoint — never via a public URL.
 */
@Entity
@Table(name = "authorized_signatories")
@Data
public class AuthorizedSignatoryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(name = "designation", nullable = false, length = 150)
    private String designation;

    @Column(name = "mobile", nullable = false, length = 20)
    private String mobile;

    @Column(name = "email", nullable = false, length = 190)
    private String email;

    /** The CRM user this profile belongs to (users.id). One profile per user (unique). Null only for legacy rows. */
    @Column(name = "user_id", unique = true)
    private Long userId;

    @JsonIgnore
    @Lob
    @Column(name = "signature_data", columnDefinition = "MEDIUMBLOB")
    private byte[] signatureData;

    @Column(name = "signature_content_type", length = 50)
    private String signatureContentType;

    @Column(name = "signature_file_name", length = 255)
    private String signatureFileName;

    @Column(name = "is_active", nullable = false)
    private Boolean active = true;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (active == null) active = true;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
