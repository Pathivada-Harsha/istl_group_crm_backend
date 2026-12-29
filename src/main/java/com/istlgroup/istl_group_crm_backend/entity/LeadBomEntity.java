package com.istlgroup.istl_group_crm_backend.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import jakarta.persistence.*;
import lombok.Data;

/**
 * A single Bill of Materials line for a lead (many per lead).
 *
 * Prepared from the lead's technical scope: {@code scopeItemId} points at the
 * {@link LeadScopeItemEntity} activity that needs this material. It is nullable
 * so a material can stand alone, and is deliberately not a hard FK because
 * scope items are soft-deleted.
 *
 * {@code amount} is normally quantity * unitRate but is persisted as supplied so
 * lump-sum lines (quantity/rate left blank) still work — same rule as
 * {@link ProjectBomEntity}.
 */
@Entity
@Table(name = "lead_bom")
@Data
public class LeadBomEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "lead_id", nullable = false)
    private Long leadId;

    @Column(name = "scope_item_id")
    private Long scopeItemId;

    @Column(name = "seq_no", nullable = false)
    private Integer seqNo = 1;

    @Column(name = "category", length = 100)
    private String category;

    @Column(name = "item_name", nullable = false, length = 300)
    private String itemName;

    @Column(name = "make", length = 150)
    private String make;

    @Column(name = "specification", columnDefinition = "TEXT")
    private String specification;

    /** Catalog item + chosen make (pick-a-make). Nullable = free-text/legacy line. */
    @Column(name = "bom_item_id")
    private Long bomItemId;

    @Column(name = "variant_id")
    private Long variantId;

    @Column(name = "unit", length = 50)
    private String unit;

    @Column(name = "quantity", precision = 18, scale = 3)
    private BigDecimal quantity = BigDecimal.ZERO;

    @Column(name = "unit_rate", precision = 18, scale = 2)
    private BigDecimal unitRate = BigDecimal.ZERO;

    @Column(name = "amount", precision = 18, scale = 2)
    private BigDecimal amount = BigDecimal.ZERO;

    @Column(name = "notes", length = 500)
    private String notes;

    // ── Auto-sizing: quantity basis snapshot (kept so a reloaded BOM stays live) ──
    /** FIXED | PER_KW | PER_STEP | FROM_SITE_VISIT | PER_WATT_PEAK | PER_INVERTER_KW | PER_MODULE | PER_INVERTER. Null = legacy static line. */
    @Column(name = "basis", length = 20)
    private String basis;

    @Column(name = "basis_value", precision = 18, scale = 4)
    private BigDecimal basisValue;

    @Column(name = "step_value", precision = 18, scale = 4)
    private BigDecimal stepValue;

    @Column(name = "site_visit_field", length = 60)
    private String siteVisitField;

    /** Numeric driver snapshot of the chosen variant (module Wp / inverter kW). */
    @Column(name = "driver_attr", precision = 18, scale = 4)
    private BigDecimal driverAttr;

    /** true = quantity auto-derives from the basis; false = user typed a manual quantity. */
    @Column(name = "auto_qty")
    private Boolean autoQty = Boolean.TRUE;

    // ── Provenance: which template version this line's basis was copied from ──
    // The basis above is a SNAPSHOT, so correcting a template never reaches leads
    // already seeded from it. Recording the version is what lets the BOM tab say
    // "this was built from an older template" and offer to re-run the suggestion.
    @Column(name = "source_template_id")
    private Long sourceTemplateId;

    @Column(name = "template_version")
    private Integer templateVersion;

    /** The standard BOM by capacity this line was copied from (lead_standard_bom.id), if any. */
    @Column(name = "standard_bom_id")
    private Long standardBomId;

    /** That standard BOM's version at the moment it was copied. */
    @Column(name = "standard_bom_version")
    private Integer standardBomVersion;

    // ── Audit ────────────────────────────────────────────────────────────────
    @Column(name = "created_by")
    private Long createdBy;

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
