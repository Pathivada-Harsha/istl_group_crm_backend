package com.istlgroup.istl_group_crm_backend.wrapperClasses;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BillDTO {
    
    private Long id;
    private String billNo;
    private String billRefId;
    
    // Vendor details
    private Long vendorId;
    private String vendorName;
    
    // PO and Quotation linking
    private Long poId;
    private String poNumber;
    private String poRefId;
    private String quotationId;
    
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate billDate;

    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate dueDate;
    
    // Amounts
    /** The FINAL total, after round-off. Output only — never read on the way in. */
    private BigDecimal totalAmount;
    private BigDecimal paidAmount;
    private BigDecimal balanceAmount;

    /** The total before round-off. Output only. */
    private BigDecimal exactTotal;

    /**
     * The round-off, in [-1.00, +1.00]. The one money field on this DTO that IS
     * read on the way in: a vendor bill is incoming, so the user may nudge the
     * automatic value to match the figure the vendor printed.
     */
    private BigDecimal roundOff;
    
    // Status
    private String status;
    
    // Project hierarchy
    private String projectId;
    private String groupId;
    private String subGroupId;
    
    // File attachment
    private String billFilePath;
    private String billFileName;
    private Long billFileSize;
    /** True when a document exists, whether stored as a BLOB (new uploads) or on disk (legacy path). */
    private Boolean hasFile;
    /** Every document on the bill: the primary file (if any) plus its attachments. */
    private Integer fileCount;
    
    // Notes
    private String notes;
    
    // Upload tracking
    private Long uploadedBy;
    private String uploadedByName;
    private LocalDateTime uploadedOn;
    
    // Audit fields
    private Long createdBy;
    private LocalDateTime createdAt;
    private Long updatedBy;
    private LocalDateTime updatedAt;
    
    // ── Warehouse-outward fields ─────────────────────────────────────────────
    /** VENDOR (default) or WAREHOUSE */
    private String sourceType;
    /** Warehouse id when sourceType=WAREHOUSE */
    private Long warehouseId;
    /** Warehouse name (enriched at read time) */
    private String warehouseName;
    /** INV-TXN reference that triggered auto-creation */
    private String invTxnRef;
    
    // Line items
    private List<BillItemDTO> items = new ArrayList<>();
    
    // Payment history
    private List<PaymentHistoryDTO> paymentHistory = new ArrayList<>();
}