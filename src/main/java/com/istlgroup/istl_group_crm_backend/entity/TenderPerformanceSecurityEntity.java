package com.istlgroup.istl_group_crm_backend.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import jakarta.persistence.*;
import lombok.Data;

/**
 * A Performance Security (usually a Performance Bank Guarantee) given to the
 * client after a tender is won. A tender can carry several — split BGs,
 * extensions, re-issues — so this is its own table on the loose-FK
 * {@code tender_id} pattern, not a block of columns on {@code tenders}.
 *
 * <p>The scanned instrument lives in this row's {@code file_data} column, which is
 * deliberately <b>not mapped</b>: every list would otherwise drag the blobs. It is
 * read and written only through the native queries on
 * {@code TenderPerformanceSecurityRepo}. The file name/type/size columns are mapped
 * read-only for the same reason — only the upload query writes them.
 */
@Entity
@Table(name = "tender_performance_securities", indexes = {
    @Index(name = "idx_tps_tender_id", columnList = "tender_id")
})
@Data
public class TenderPerformanceSecurityEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tender_id", nullable = false)
    private Long tenderId;

    @Column(name = "instrument_type", length = 60)
    private String instrumentType;

    @Column(name = "amount", precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(name = "bg_number", length = 120)
    private String bgNumber;

    @Column(name = "issuing_bank", length = 200)
    private String issuingBank;

    @Column(name = "issuing_branch", length = 200)
    private String issuingBranch;

    @Column(name = "beneficiary_name", length = 300)
    private String beneficiaryName;

    @Column(name = "issue_date")
    private LocalDate issueDate;

    @Column(name = "valid_till")
    private LocalDate validTill;

    @Column(name = "claim_period_till")
    private LocalDate claimPeriodTill;

    @Column(name = "paid_from_account", length = 200)
    private String paidFromAccount;

    @Column(name = "reference_no", length = 120)
    private String referenceNo;

    @Column(name = "status", length = 40)
    private String status;

    @Column(name = "submitted_date")
    private LocalDate submittedDate;

    @Column(name = "released_date")
    private LocalDate releasedDate;

    @Column(name = "released_amount", precision = 18, scale = 2)
    private BigDecimal releasedAmount;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    // ── scan metadata (bytes are in the unmapped file_data column) ──
    @Column(name = "file_name", length = 500, insertable = false, updatable = false)
    private String fileName;

    @Column(name = "file_type", length = 100, insertable = false, updatable = false)
    private String fileType;

    @Column(name = "file_size", insertable = false, updatable = false)
    private Long fileSize;

    // ── audit ──
    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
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
