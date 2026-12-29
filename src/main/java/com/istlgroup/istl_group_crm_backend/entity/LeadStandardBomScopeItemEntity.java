package com.istlgroup.istl_group_crm_backend.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import jakarta.persistence.*;
import lombok.Data;

/**
 * An optional capacity-specific scope line of a {@link LeadStandardBomEntity}. The same
 * shape as {@link LeadScopeTemplateItemEntity}; when a standard BOM has none, the scope
 * comes from its project-type template as before.
 */
@Entity
@Table(name = "lead_standard_bom_scope_items")
@Data
public class LeadStandardBomScopeItemEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "standard_bom_id", nullable = false)
    private Long standardBomId;

    @Column(name = "seq_no", nullable = false)
    private Integer seqNo = 1;

    @Column(name = "activity", nullable = false, length = 500)
    private String activity;

    @Column(name = "category", length = 50)
    private String category;

    @Column(name = "specification", columnDefinition = "TEXT")
    private String specification;

    @Column(name = "unit", length = 50)
    private String unit;

    /** This line's share of 100%, as on {@link LeadScopeTemplateItemEntity#getWeightPct()}. */
    @Column(name = "weight_pct", precision = 9, scale = 6)
    private BigDecimal weightPct;

    @Column(name = "weight_manual", nullable = false)
    private Boolean weightManual = false;

    @Column(name = "notes", length = 500)
    private String notes;

    /** Sub-item breakdown JSON, same shape as {@link LeadScopeTemplateItemEntity#getSubItems()}. */
    @Column(name = "sub_items", columnDefinition = "JSON")
    private String subItems;

    // ── Audit ────────────────────────────────────────────────────────────────
    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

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
