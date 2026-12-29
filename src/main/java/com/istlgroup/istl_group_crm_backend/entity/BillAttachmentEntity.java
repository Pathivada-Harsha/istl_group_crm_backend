package com.istlgroup.istl_group_crm_backend.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;
import lombok.Data;

/**
 * One extra document attached to a received bill (the vendor's invoice pages, a
 * delivery challan, a weighbridge slip, ...). A bill can carry any number of them.
 *
 * <p>The bill's original single document still lives on {@link BillEntity}
 * ({@code bill_file_data} / legacy {@code bill_file_path}) and is listed first as the
 * "primary" file; these rows are everything uploaded alongside it.
 *
 * <p>Never load this entity on a read path that only needs the list: {@code file_data}
 * is a blob and {@code @Basic(LAZY)} is a no-op in this build. Use the projections on
 * {@code BillAttachmentRepository}.
 */
@Entity
@Table(name = "bill_attachments", indexes = {
    @Index(name = "idx_bill_attachments_bill", columnList = "bill_id")
})
@Data
public class BillAttachmentEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "bill_id", nullable = false)
    private Long billId;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "file_size", nullable = false)
    private Long fileSize;

    @Column(name = "file_data", nullable = false, columnDefinition = "MEDIUMBLOB")
    private byte[] fileData;

    @Column(name = "uploaded_by")
    private Long uploadedBy;

    @Column(name = "uploaded_at", nullable = false)
    private LocalDateTime uploadedAt;

    @PrePersist
    protected void onCreate() {
        if (uploadedAt == null) uploadedAt = LocalDateTime.now();
    }
}
