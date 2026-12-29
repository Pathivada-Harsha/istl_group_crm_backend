package com.istlgroup.istl_group_crm_backend.repo;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.istlgroup.istl_group_crm_backend.entity.BillAttachmentEntity;

/**
 * Bill attachments. The list and lookups are scalar projections so the blob is read
 * only when a file is actually viewed or downloaded.
 */
@Repository
public interface BillAttachmentRepository extends JpaRepository<BillAttachmentEntity, Long> {

    /** Everything about an attachment except its bytes. */
    interface Meta {
        Long getId();
        String getFileName();
        String getContentType();
        Long getFileSize();
        Long getUploadedBy();
        LocalDateTime getUploadedAt();
    }

    @Query("SELECT a.id AS id, a.fileName AS fileName, a.contentType AS contentType, a.fileSize AS fileSize, "
         + "a.uploadedBy AS uploadedBy, a.uploadedAt AS uploadedAt "
         + "FROM BillAttachmentEntity a WHERE a.billId = :billId ORDER BY a.uploadedAt ASC, a.id ASC")
    List<Meta> findMetaByBillId(@Param("billId") Long billId);

    /** The attachment only when it belongs to {@code billId} — anything else is "not found". */
    @Query("SELECT a.id AS id, a.fileName AS fileName, a.contentType AS contentType, a.fileSize AS fileSize, "
         + "a.uploadedBy AS uploadedBy, a.uploadedAt AS uploadedAt "
         + "FROM BillAttachmentEntity a WHERE a.id = :id AND a.billId = :billId")
    Optional<Meta> findMeta(@Param("billId") Long billId, @Param("id") Long id);

    @Query("SELECT a.fileData FROM BillAttachmentEntity a WHERE a.id = :id AND a.billId = :billId")
    Optional<byte[]> findFileData(@Param("billId") Long billId, @Param("id") Long id);

    long countByBillId(Long billId);

    @Modifying
    @Query("DELETE FROM BillAttachmentEntity a WHERE a.id = :id AND a.billId = :billId")
    int deleteFromBill(@Param("billId") Long billId, @Param("id") Long id);
}
