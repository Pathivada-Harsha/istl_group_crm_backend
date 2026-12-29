package com.istlgroup.istl_group_crm_backend.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.istlgroup.istl_group_crm_backend.entity.BillAttachmentEntity;
import com.istlgroup.istl_group_crm_backend.entity.BillEntity;
import com.istlgroup.istl_group_crm_backend.repo.BillAttachmentRepository;
import com.istlgroup.istl_group_crm_backend.repo.BillRepository;
import com.istlgroup.istl_group_crm_backend.repo.UsersRepo;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Every document of a received bill, as one list.
 *
 * <p>A bill used to hold exactly one file, on the bill row itself. That file is still
 * there and is listed FIRST with {@code primary: true} (id {@code "primary"}); it is
 * served by the existing {@code /bills/{id}/view|download}. Every further upload is a
 * {@link BillAttachmentEntity} row. Nothing was migrated, so no old file can be lost —
 * including the ones still on disk under the legacy path.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillAttachmentService {

    public static final String PRIMARY = "primary";

    private final BillRepository billRepository;
    private final BillAttachmentRepository attachmentRepository;
    private final BillService billService;
    private final UsersRepo usersRepo;

    /** The primary file (if any), then the attachments, oldest first. No bytes. */
    public List<Map<String, Object>> list(Long billId) {
        BillEntity bill = requireBill(billId);
        List<Map<String, Object>> out = new ArrayList<>();
        if (hasPrimary(bill)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", PRIMARY);
            m.put("primary", true);
            m.put("fileName", bill.getBillFileName() != null ? bill.getBillFileName() : "Bill document");
            m.put("contentType", bill.getBillFileContentType());
            m.put("fileSize", bill.getBillFileSize());
            m.put("uploadedAt", bill.getUploadedOn());
            out.add(m);
        }
        for (BillAttachmentRepository.Meta a : attachmentRepository.findMetaByBillId(billId)) {
            out.add(metaMap(a));
        }
        return out;
    }

    /**
     * Adds files to a bill. All are validated before any is stored, so a bad third
     * file never leaves the first two saved without it.
     */
    @Transactional
    public List<Map<String, Object>> upload(Long billId, List<MultipartFile> files, Long userId) throws IOException {
        requireBill(billId);
        if (files == null || files.isEmpty()) throw new RuntimeException("No files were sent");
        for (MultipartFile f : files) {
            String name = f.getOriginalFilename() != null ? f.getOriginalFilename() : "file";
            if (f.isEmpty()) throw new RuntimeException(name + " is empty");
            if (f.getSize() > BillService.MAX_FILE_SIZE) throw new RuntimeException(name + " exceeds the 10MB limit");
            if (!BillService.isValidFileType(f.getContentType())) {
                throw new RuntimeException(name + ": only PDF, PNG, JPG, JPEG files are allowed");
            }
        }
        List<Map<String, Object>> saved = new ArrayList<>();
        for (MultipartFile f : files) {
            BillAttachmentEntity a = new BillAttachmentEntity();
            a.setBillId(billId);
            a.setFileName(f.getOriginalFilename() != null ? f.getOriginalFilename() : "file");
            a.setContentType(f.getContentType());
            a.setFileSize(f.getSize());
            a.setFileData(f.getBytes());
            a.setUploadedBy(userId);
            a = attachmentRepository.save(a);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("primary", false);
            m.put("fileName", a.getFileName());
            m.put("contentType", a.getContentType());
            m.put("fileSize", a.getFileSize());
            m.put("uploadedAt", a.getUploadedAt());
            m.put("uploadedByName", userName(userId));
            saved.add(m);
        }
        log.info("Attached {} file(s) to bill {} by user {}", saved.size(), billId, userId);
        return saved;
    }

    /** A file's name, content type and bytes — {@code fileId} is an attachment id or "primary". */
    public FileContent content(Long billId, String fileId) throws IOException {
        if (PRIMARY.equals(fileId)) {
            BillEntity bill = requireBill(billId);
            if (!hasPrimary(bill)) throw new RuntimeException("File not found");
            return new FileContent(bill.getBillFileName() != null ? bill.getBillFileName() : "bill-document",
                    billService.getBillFileContentType(billId), billService.getBillFileBytes(billId));
        }
        Long id = parseId(fileId);
        requireBill(billId);
        BillAttachmentRepository.Meta meta = attachmentRepository.findMeta(billId, id)
                .orElseThrow(() -> new RuntimeException("File not found"));
        byte[] data = attachmentRepository.findFileData(billId, id)
                .orElseThrow(() -> new RuntimeException("File not found"));
        return new FileContent(meta.getFileName(), meta.getContentType(), data);
    }

    /** Removes one file. The primary file is cleared off the bill row; an attachment row is deleted. */
    @Transactional
    public void delete(Long billId, String fileId, Long userId) {
        BillEntity bill = requireBill(billId);
        if (PRIMARY.equals(fileId)) {
            if (!hasPrimary(bill)) throw new RuntimeException("File not found");
            bill.setBillFileData(null);
            bill.setBillFileContentType(null);
            bill.setBillFileName(null);
            bill.setBillFileSize(null);
            bill.setBillFilePath(null);
            bill.setUpdatedBy(userId);
            bill.setUpdatedAt(java.time.LocalDateTime.now());
            billRepository.save(bill);
        } else if (attachmentRepository.deleteFromBill(billId, parseId(fileId)) == 0) {
            throw new RuntimeException("File not found");
        }
        log.info("Removed file {} from bill {} by user {}", fileId, billId, userId);
    }

    public record FileContent(String fileName, String contentType, byte[] data) {}

    // ── helpers ──────────────────────────────────────────────────────────────

    private BillEntity requireBill(Long billId) {
        return billRepository.findByIdAndNotDeleted(billId)
                .orElseThrow(() -> new RuntimeException("Bill not found: " + billId));
    }

    /** Same rule as BillService.hasStoredFile: a BLOB, or a legacy path on disk. */
    private static boolean hasPrimary(BillEntity bill) {
        if (bill.getBillFileData() != null && bill.getBillFileData().length > 0) return true;
        return bill.getBillFilePath() != null && !bill.getBillFilePath().isBlank();
    }

    private static Long parseId(String fileId) {
        try {
            return Long.valueOf(fileId);
        } catch (NumberFormatException e) {
            throw new RuntimeException("File not found");
        }
    }

    private Map<String, Object> metaMap(BillAttachmentRepository.Meta a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("primary", false);
        m.put("fileName", a.getFileName());
        m.put("contentType", a.getContentType());
        m.put("fileSize", a.getFileSize());
        m.put("uploadedAt", a.getUploadedAt());
        m.put("uploadedByName", userName(a.getUploadedBy()));
        return m;
    }

    private String userName(Long userId) {
        if (userId == null) return null;
        return usersRepo.findById(userId).map(u -> u.getName()).orElse(null);
    }
}
