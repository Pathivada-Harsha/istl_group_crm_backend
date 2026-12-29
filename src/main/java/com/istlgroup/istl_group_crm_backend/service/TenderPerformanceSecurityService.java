package com.istlgroup.istl_group_crm_backend.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.istlgroup.istl_group_crm_backend.customException.CustomException;
import com.istlgroup.istl_group_crm_backend.entity.OrderBookEntity;
import com.istlgroup.istl_group_crm_backend.entity.TenderEntity;
import com.istlgroup.istl_group_crm_backend.entity.TenderPerformanceSecurityEntity;
import com.istlgroup.istl_group_crm_backend.repo.OrderBookRepo;
import com.istlgroup.istl_group_crm_backend.repo.TenderPerformanceSecurityRepo;
import com.istlgroup.istl_group_crm_backend.repo.TenderRepo;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.TenderPerformanceSecurityWrapper;

/**
 * Performance Securities (PBGs) of a won tender. Recorded against the tender —
 * the obligation comes from the LoA — and shown read-only on the project the
 * tender's order book created.
 */
@Service
public class TenderPerformanceSecurityService {

    public static final String WON = "Won";
    public static final Set<String> STATUSES = Set.of("Pending", "Submitted", "Extended", "Released", "Invoked");
    private static final long MAX_FILE_BYTES = 20L * 1024 * 1024;

    @Autowired private TenderPerformanceSecurityRepo repo;
    @Autowired private TenderRepo tenderRepo;
    @Autowired private OrderBookRepo orderBookRepo;
    @Autowired private TenderService tenderService;

    // ── tender side ──────────────────────────────────────────────────────
    @Transactional(readOnly = true)
    public List<TenderPerformanceSecurityWrapper> list(Long tenderId, Long userId, String userRole) throws CustomException {
        tenderService.findVisibleTender(tenderId, userId, userRole);
        return toWrappers(repo.findByTenderIdAndDeletedAtIsNullOrderByIssueDateAscIdAsc(tenderId));
    }

    @Transactional(rollbackFor = Exception.class)
    public TenderPerformanceSecurityWrapper create(Long tenderId, TenderPerformanceSecurityWrapper w,
                                                   Long userId, String userRole) throws CustomException {
        requireWon(tenderService.findVisibleTender(tenderId, userId, userRole));
        TenderPerformanceSecurityEntity e = new TenderPerformanceSecurityEntity();
        e.setTenderId(tenderId);
        e.setCreatedBy(userId);
        apply(e, w);
        return toWrapper(repo.save(e));
    }

    @Transactional(rollbackFor = Exception.class)
    public TenderPerformanceSecurityWrapper update(Long id, TenderPerformanceSecurityWrapper w,
                                                   Long userId, String userRole) throws CustomException {
        TenderPerformanceSecurityEntity e = findVisible(id, userId, userRole);
        requireWon(tenderRepo.findByIdAndDeletedAtIsNull(e.getTenderId()).orElse(null));
        apply(e, w);
        return toWrapper(repo.save(e));
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id, Long userId, String userRole) throws CustomException {
        TenderPerformanceSecurityEntity e = findVisible(id, userId, userRole);
        e.setDeletedAt(LocalDateTime.now());
        repo.save(e);
    }

    @Transactional(rollbackFor = Exception.class)
    public TenderPerformanceSecurityWrapper uploadFile(Long id, MultipartFile file, Long userId, String userRole)
            throws CustomException {
        TenderPerformanceSecurityEntity e = findVisible(id, userId, userRole);
        if (file == null || file.isEmpty()) throw new CustomException("No file provided");
        if (file.getSize() > MAX_FILE_BYTES) throw new CustomException("File exceeds the 20 MB limit");
        String name = file.getOriginalFilename() != null ? file.getOriginalFilename() : "pbg";
        String mime = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        String lower = name.toLowerCase();
        boolean pdf = mime.contains("pdf") || lower.endsWith(".pdf");
        boolean image = mime.startsWith("image/") || lower.matches(".*\\.(jpe?g|png)$");
        if (!pdf && !image) throw new CustomException("Only PDF, JPG or PNG files are supported");
        if (mime.isBlank()) mime = pdf ? "application/pdf" : "image/" + (lower.endsWith(".png") ? "png" : "jpeg");
        try {
            repo.storeFile(e.getId(), file.getBytes(), clip(name, 500), clip(mime, 100), file.getSize());
        } catch (IOException ex) {
            throw new CustomException("Could not store the file: " + ex.getMessage());
        }
        e.setFileName(clip(name, 500));
        e.setFileType(clip(mime, 100));
        e.setFileSize(file.getSize());
        return toWrapper(e);
    }

    /** The scan as {fileName, fileType, data}. */
    @Transactional(readOnly = true)
    public Map<String, Object> getFile(Long id, Long userId, String userRole) throws CustomException {
        TenderPerformanceSecurityEntity e = findVisible(id, userId, userRole);
        byte[] data = repo.findFileDataById(id);
        if (data == null || data.length == 0) throw new CustomException("No file attached to this performance security");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("fileName", e.getFileName() != null ? e.getFileName() : "performance-security");
        out.put("fileType", e.getFileType() != null ? e.getFileType() : "application/octet-stream");
        out.put("data", data);
        return out;
    }

    // ── project side (read-only) ─────────────────────────────────────────
    /**
     * The tender behind a project and its securities, or {@code tender: null} when the
     * project did not come from a tender. Resolved through the order book's tender_id,
     * falling back to tenders.project_id.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> forProject(String projectUniqueId) {
        TenderEntity t = null;
        for (OrderBookEntity ob : orderBookRepo.findByProjectIdAndDeletedAtIsNull(projectUniqueId)) {
            if (ob.getTenderId() == null) continue;
            t = tenderRepo.findByIdAndDeletedAtIsNull(ob.getTenderId()).orElse(null);
            if (t != null) break;
        }
        if (t == null) t = tenderRepo.findFirstByProjectIdAndDeletedAtIsNull(projectUniqueId).orElse(null);

        Map<String, Object> out = new LinkedHashMap<>();
        if (t == null) {
            out.put("tender", null);
            out.put("securities", List.of());
            return out;
        }
        Map<String, Object> tender = new LinkedHashMap<>();
        tender.put("id", t.getId());
        tender.put("tenderNumber", t.getTenderNumber());
        tender.put("tenderName", t.getTenderName());
        tender.put("status", t.getStatus());
        tender.put("contractValue", s(t.getContractValue()));
        tender.put("performanceSecurityPct", s(t.getPerformanceSecurityPct()));
        out.put("tender", tender);
        out.put("securities", toWrappers(repo.findByTenderIdAndDeletedAtIsNullOrderByIssueDateAscIdAsc(t.getId())));
        return out;
    }

    // ── internals ────────────────────────────────────────────────────────
    private TenderPerformanceSecurityEntity findVisible(Long id, Long userId, String userRole) throws CustomException {
        TenderPerformanceSecurityEntity e = repo.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new CustomException("Performance security not found"));
        tenderService.findVisibleTender(e.getTenderId(), userId, userRole);
        return e;
    }

    private void requireWon(TenderEntity t) throws CustomException {
        if (t == null) throw new CustomException("Tender not found");
        if (!WON.equals(t.getStatus())) {
            throw new CustomException("Performance security can only be recorded for a Won tender");
        }
    }

    private void apply(TenderPerformanceSecurityEntity e, TenderPerformanceSecurityWrapper w) throws CustomException {
        BigDecimal amount = bd(w.getAmount());
        if (amount == null || amount.signum() <= 0) throw new CustomException("Enter the amount (greater than 0)");
        String status = w.getStatus() == null || w.getStatus().isBlank() ? "Pending" : w.getStatus().trim();
        if (!STATUSES.contains(status)) throw new CustomException("Unknown status: " + status);

        LocalDate issue = dt(w.getIssueDate());
        LocalDate validTill = dt(w.getValidTill());
        LocalDate claimTill = dt(w.getClaimPeriodTill());
        if (issue != null && validTill != null && validTill.isBefore(issue)) {
            throw new CustomException("Valid till cannot be before the issue date");
        }
        if (validTill != null && claimTill != null && claimTill.isBefore(validTill)) {
            throw new CustomException("Claim period cannot end before the validity date");
        }
        LocalDate releasedDate = dt(w.getReleasedDate());
        BigDecimal releasedAmount = bd(w.getReleasedAmount());
        if ("Released".equals(status) && releasedDate == null) {
            throw new CustomException("Enter the release date for a released security");
        }
        if (releasedAmount != null && releasedAmount.compareTo(amount) > 0) {
            throw new CustomException("Released amount cannot exceed the security amount");
        }

        e.setInstrumentType(clip(w.getInstrumentType(), 60));
        e.setAmount(amount);
        e.setBgNumber(clip(w.getBgNumber(), 120));
        e.setIssuingBank(clip(w.getIssuingBank(), 200));
        e.setIssuingBranch(clip(w.getIssuingBranch(), 200));
        e.setBeneficiaryName(clip(w.getBeneficiaryName(), 300));
        e.setIssueDate(issue);
        e.setValidTill(validTill);
        e.setClaimPeriodTill(claimTill);
        e.setPaidFromAccount(clip(w.getPaidFromAccount(), 200));
        e.setReferenceNo(clip(w.getReferenceNo(), 120));
        e.setStatus(status);
        e.setSubmittedDate(dt(w.getSubmittedDate()));
        e.setReleasedDate(releasedDate);
        e.setReleasedAmount(releasedAmount);
        e.setNotes(w.getNotes() == null || w.getNotes().isBlank() ? null : w.getNotes().trim());
    }

    private List<TenderPerformanceSecurityWrapper> toWrappers(List<TenderPerformanceSecurityEntity> rows) {
        List<TenderPerformanceSecurityWrapper> out = new ArrayList<>();
        for (TenderPerformanceSecurityEntity e : rows) out.add(toWrapper(e));
        return out;
    }

    private TenderPerformanceSecurityWrapper toWrapper(TenderPerformanceSecurityEntity e) {
        TenderPerformanceSecurityWrapper w = new TenderPerformanceSecurityWrapper();
        w.setId(e.getId());
        w.setTenderId(e.getTenderId());
        w.setInstrumentType(e.getInstrumentType());
        w.setAmount(s(e.getAmount()));
        w.setBgNumber(e.getBgNumber());
        w.setIssuingBank(e.getIssuingBank());
        w.setIssuingBranch(e.getIssuingBranch());
        w.setBeneficiaryName(e.getBeneficiaryName());
        w.setIssueDate(s(e.getIssueDate()));
        w.setValidTill(s(e.getValidTill()));
        w.setClaimPeriodTill(s(e.getClaimPeriodTill()));
        w.setPaidFromAccount(e.getPaidFromAccount());
        w.setReferenceNo(e.getReferenceNo());
        w.setStatus(e.getStatus());
        w.setSubmittedDate(s(e.getSubmittedDate()));
        w.setReleasedDate(s(e.getReleasedDate()));
        w.setReleasedAmount(s(e.getReleasedAmount()));
        w.setNotes(e.getNotes());
        w.setFileName(e.getFileName());
        w.setFileType(e.getFileType());
        w.setFileSize(e.getFileSize());
        w.setCreatedAt(e.getCreatedAt() == null ? null : e.getCreatedAt().toString());
        w.setUpdatedAt(e.getUpdatedAt() == null ? null : e.getUpdatedAt().toString());
        return w;
    }

    private static BigDecimal bd(String v) {
        if (v == null || v.trim().isEmpty()) return null;
        try { return new BigDecimal(v.trim()); } catch (Exception e) { return null; }
    }

    private static LocalDate dt(String v) {
        if (v == null || v.trim().isEmpty()) return null;
        String t = v.trim();
        try { return LocalDate.parse(t.length() > 10 ? t.substring(0, 10) : t); } catch (Exception e) { return null; }
    }

    private static String clip(String v, int max) {
        if (v == null) return null;
        String t = v.trim();
        if (t.isEmpty()) return null;
        return t.length() <= max ? t : t.substring(0, max).trim();
    }

    private static String s(BigDecimal b) { return b == null ? null : b.toPlainString(); }
    private static String s(LocalDate d) { return d == null ? null : d.toString(); }
}
