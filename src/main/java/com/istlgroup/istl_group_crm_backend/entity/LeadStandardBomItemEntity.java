package com.istlgroup.istl_group_crm_backend.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import jakarta.persistence.*;
import lombok.Data;

/**
 * One fixed BOM line of a {@link LeadStandardBomEntity}: item, make, quantity, unit and
 * unit rate as the admin entered them. Unlike a template line there is no basis — the
 * quantity is the answer, never a formula.
 */
@Entity
@Table(name = "lead_standard_bom_items")
@Data
public class LeadStandardBomItemEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "standard_bom_id", nullable = false)
    private Long standardBomId;

    @Column(name = "seq_no", nullable = false)
    private Integer seqNo = 1;

    /** Scope activity this material sits under (by name); null = "General". */
    @Column(name = "scope_activity", length = 500)
    private String scopeActivity;

    @Column(name = "category", length = 100)
    private String category;

    @Column(name = "item_name", nullable = false, length = 300)
    private String itemName;

    @Column(name = "match_key", length = 300)
    private String matchKey;

    /** Catalog item (bom_items_master.id); null = free-text line. */
    @Column(name = "bom_item_id")
    private Long bomItemId;

    /** Chosen make (bom_item_variants.id); null = free-text make. */
    @Column(name = "variant_id")
    private Long variantId;

    @Column(name = "make", length = 150)
    private String make;

    @Column(name = "specification", columnDefinition = "TEXT")
    private String specification;

    @Column(name = "unit", length = 50)
    private String unit;

    /** Fixed quantity. Null only on a line copied from a formula that could not size it; a save requires it. */
    @Column(name = "quantity", precision = 18, scale = 4)
    private BigDecimal quantity;

    @Column(name = "unit_rate", precision = 18, scale = 2)
    private BigDecimal unitRate;

    /** When this unit rate was last entered or changed — drives the "price is old" warning. */
    @Column(name = "rate_updated_at")
    private LocalDateTime rateUpdatedAt;

    @Column(name = "notes", length = 500)
    private String notes;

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
