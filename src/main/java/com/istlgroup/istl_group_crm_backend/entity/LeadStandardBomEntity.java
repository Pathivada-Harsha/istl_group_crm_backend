package com.istlgroup.istl_group_crm_backend.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import jakarta.persistence.*;
import lombok.Data;

/**
 * A fixed, ready-made BOM for one exact capacity (kW) of a project-type template
 * ({@link LeadScopeTemplateEntity}). Its lines are {@link LeadStandardBomItemEntity}
 * (fixed quantities and rates, not formulas) and, optionally, a capacity-specific scope
 * in {@link LeadStandardBomScopeItemEntity}.
 *
 * <p>"Suggest scope / BOM" uses it when a lead's or project's capacity matches
 * {@code capacityKw} exactly. The lead or project gets a COPY stamped with this id and
 * {@code version}; editing the standard never changes an existing lead or project.
 */
@Entity
@Table(name = "lead_standard_bom")
@Data
public class LeadStandardBomEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "template_id", nullable = false)
    private Long templateId;

    @Column(name = "project_type", nullable = false, length = 150)
    private String projectType;

    /** The exact capacity this BOM is for, in kW. One live standard per template and capacity. */
    @Column(name = "capacity_kw", nullable = false, precision = 12, scale = 3)
    private BigDecimal capacityKw;

    @Column(name = "notes", length = 500)
    private String notes;

    /** Bumped on every save; a lead or project records the version it copied. */
    @Column(name = "version", nullable = false)
    private Integer version = 1;

    // ── Audit ────────────────────────────────────────────────────────────────
    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
