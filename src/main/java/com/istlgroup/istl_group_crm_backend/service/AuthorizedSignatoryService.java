package com.istlgroup.istl_group_crm_backend.service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.istlgroup.istl_group_crm_backend.audit.Audited;
import com.istlgroup.istl_group_crm_backend.customException.NotPermittedException;
import com.istlgroup.istl_group_crm_backend.entity.AuthorizedSignatoryEntity;
import com.istlgroup.istl_group_crm_backend.entity.PurchaseOrderEntity;
import com.istlgroup.istl_group_crm_backend.repo.AuthorizedSignatoryRepository;
import com.istlgroup.istl_group_crm_backend.entity.UsersEntity;
import com.istlgroup.istl_group_crm_backend.repo.UsersRepo;
import com.istlgroup.istl_group_crm_backend.repo.PurchaseOrderRepository;
import com.istlgroup.istl_group_crm_backend.repo.UserPagePermissionRepo;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.PoDocumentRequest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Master data + PO assignment for Authorized Signatories.
 *
 * <p>Every public entry point that takes a {@code userId} enforces its own permission from the
 * database (same source as login) — the controller never decides authorization on its own.
 *
 * <p>PO lifecycle: while the PO is Draft the assignment can change and the snapshot is refreshed on
 * every generate. Once the PO is issued (status leaves Draft/Cancelled) {@link #freezeIfIssued} stamps
 * {@code signatory_frozen_at}; from then on nothing in the master can alter what the PO prints.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuthorizedSignatoryService {

    public static final String P_VIEW   = "authorized_signatories.view";
    public static final String P_CREATE = "authorized_signatories.create";
    public static final String P_EDIT   = "authorized_signatories.edit";
    public static final String P_TOGGLE = "authorized_signatories.toggle_status";
    public static final String P_ASSIGN = "authorized_signatories.assign_to_po";

    private static final long MAX_SIGNATURE_BYTES = 2L * 1024 * 1024;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AuthorizedSignatoryRepository repo;
    private final PurchaseOrderRepository poRepo;
    private final UserPagePermissionRepo permRepo;
    private final UsersRepo usersRepo;

    // ───────────────────────── permissions ─────────────────────────

    public boolean has(Long userId, String permission) {
        return userId != null && permRepo.countPagePermission(userId, permission) > 0;
    }

    public void require(Long userId, String permission) {
        if (!has(userId, permission)) {
            throw new NotPermittedException("You do not have permission to perform this action.");
        }
    }

    // ───────────────────────── master CRUD ─────────────────────────

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long userId, String q, Boolean active) {
        require(userId, P_VIEW);
        return repo.search(blankToNull(q), active).stream().map(this::toMap).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> get(Long userId, Long id) {
        require(userId, P_VIEW);
        return toMap(load(id));
    }

    @Audited(module = "AUTHORIZED_SIGNATORIES", operation = "CREATE", description = "Authorized signatory created")
    @Transactional
    public Map<String, Object> create(Long userId, Map<String, String> f, MultipartFile signature) {
        require(userId, P_CREATE);
        AuthorizedSignatoryEntity e = new AuthorizedSignatoryEntity();
        Long targetUser = parseLong(f.get("userId"));
        if (targetUser == null) throw new IllegalArgumentException("Select a user");
        UsersEntity u = usersRepo.findById(targetUser).orElseThrow(() -> new IllegalArgumentException("User not found"));
        if (u.getIs_active() != null && u.getIs_active() != 1L) throw new IllegalArgumentException("The selected user is inactive");
        if (repo.findByUserId(targetUser).isPresent()) throw new IllegalArgumentException("An authorized signatory profile already exists for this user");
        e.setUserId(targetUser);
        e.setFullName(u.getName());
        apply(e, f);
        if (signature == null || signature.isEmpty()) {
            throw new IllegalArgumentException("Signature image is required");
        }
        applySignature(e, signature);
        e.setActive(true);
        e.setCreatedBy(userId);
        e.setUpdatedBy(userId);
        return toMap(repo.save(e));
    }

    @Audited(module = "AUTHORIZED_SIGNATORIES", operation = "UPDATE", description = "Authorized signatory updated")
    @Transactional
    public Map<String, Object> update(Long userId, Long id, Map<String, String> f, MultipartFile signature) {
        require(userId, P_EDIT);
        AuthorizedSignatoryEntity e = load(id);
        if (e.getUserId() != null) usersRepo.findById(e.getUserId()).ifPresent(u -> e.setFullName(u.getName()));
        apply(e, f);
        if (signature != null && !signature.isEmpty()) applySignature(e, signature);
        e.setUpdatedBy(userId);
        return toMap(repo.save(e));
    }

    @Audited(module = "AUTHORIZED_SIGNATORIES", operation = "STATUS_CHANGE", description = "Authorized signatory activated/deactivated")
    @Transactional
    public Map<String, Object> setActive(Long userId, Long id, boolean active) {
        require(userId, P_TOGGLE);
        AuthorizedSignatoryEntity e = load(id);
        e.setActive(active);
        e.setUpdatedBy(userId);
        return toMap(repo.save(e));
    }

    /** All active signatories — selectable on a PO of any Group / Sub-Group. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> eligible(Long userId) {
        require(userId, P_ASSIGN);
        return repo.findAllActive()
            .stream().map(this::toMap).collect(Collectors.toList());
    }

    /** Active CRM users that can be turned into a signatory profile (a user may have only one). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> selectableUsers(Long userId, Long includeProfileId) {
        if (!has(userId, P_CREATE) && !has(userId, P_EDIT)) throw new NotPermittedException("You do not have permission to perform this action.");
        java.util.Set<Long> taken = repo.findByUserIdIsNotNull().stream()
                .filter(s -> !s.getId().equals(includeProfileId)).map(AuthorizedSignatoryEntity::getUserId)
                .collect(Collectors.toSet());
        // Read straight from the users table (active only). SUPERADMIN: everyone. Others: themselves plus everyone
        // under them (direct + indirect reports via manager_id, or created by them).
        UsersEntity me = usersRepo.findById(userId).orElseThrow(() -> new NotPermittedException("Invalid user"));
        List<UsersEntity> all = usersRepo.findAllActiveUsers();
        java.util.Set<Long> visible = new java.util.HashSet<>();
        if ("SUPERADMIN".equalsIgnoreCase(me.getRole())) {
            all.forEach(u -> visible.add(u.getId()));
        } else {
            visible.add(userId);
            boolean grew = true;
            while (grew) {
                grew = false;
                for (UsersEntity u : all) {
                    if (visible.contains(u.getId())) continue;
                    boolean underMe = (u.getManagerId() != null && visible.contains(u.getManagerId()))
                            || (u.getCreated_by() != null && visible.contains(u.getCreated_by()));
                    if (underMe) { visible.add(u.getId()); grew = true; }
                }
            }
        }
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (UsersEntity u : all) {
            if (!visible.contains(u.getId()) || taken.contains(u.getId())) continue;
            out.add(userRow(u.getId(), u.getName(), u.getDesignation(), u.getPhone(), u.getEmail()));
        }
        return out;
    }

    private static Map<String, Object> userRow(Long id, String name, String designation, String phone, String email) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id); m.put("name", name); m.put("designation", designation); m.put("phone", phone); m.put("email", email);
        return m;
    }

    /** Signature of a master record — for the master page and for the PO form preview. */
    @Transactional(readOnly = true)
    public AuthorizedSignatoryEntity signatureOf(Long userId, Long id) {
        if (!has(userId, P_VIEW) && !has(userId, P_ASSIGN)) {
            throw new NotPermittedException("You do not have permission to view signatures.");
        }
        AuthorizedSignatoryEntity e = load(id);
        if (e.getSignatureData() == null) throw new IllegalArgumentException("No signature on file");
        return e;
    }

    // ───────────────────────── PO assignment ─────────────────────────

    /**
     * Validates a signatory choice for a PO that is being created/edited, BEFORE anything is written.
     * Checks existence, active and (if it is a change) the assign permission.
     */
    @Transactional(readOnly = true)
    public AuthorizedSignatoryEntity validateForPo(Long userId, Long signatoryId, Long currentId) {
        if (signatoryId == null) throw new IllegalArgumentException("Authorized Signatory is required");
        boolean changed = !signatoryId.equals(currentId);
        if (changed) require(userId, P_ASSIGN);
        AuthorizedSignatoryEntity s = load(signatoryId);
        if (changed && !Boolean.TRUE.equals(s.getActive())) {
            throw new IllegalArgumentException("The selected Authorized Signatory is inactive");
        }
        return s;
    }

    /** Assign (or re-assign) while the PO is Draft; refreshes the snapshot. */
    @Audited(module = "PURCHASE_ORDERS", operation = "ASSIGN_SIGNATORY", description = "Authorized signatory assigned to PO")
    @Transactional
    public PurchaseOrderEntity assignToPo(Long userId, Long poId, Long signatoryId) {
        return assign(userId, poId, signatoryId, true);
    }

    /**
     * Same as {@link #assignToPo} but for the create/edit endpoints, which have ALREADY checked the
     * lock against the PO's pre-write state (an edit may legitimately move a PO out of Draft in the
     * same request). Freezes straight away if the PO was written as non-Draft.
     */
    @Audited(module = "PURCHASE_ORDERS", operation = "ASSIGN_SIGNATORY", description = "Authorized signatory assigned to PO")
    @Transactional
    public PurchaseOrderEntity assignAfterWrite(Long userId, Long poId, Long signatoryId) {
        return assign(userId, poId, signatoryId, false);
    }

    private PurchaseOrderEntity assign(Long userId, Long poId, Long signatoryId, boolean enforceLock) {
        PurchaseOrderEntity po = poRepo.findById(poId)
                .orElseThrow(() -> new IllegalArgumentException("Purchase order not found: " + poId));
        if (signatoryId == null) throw new IllegalArgumentException("Authorized Signatory is required");
        if (enforceLock && signatoryId.equals(po.getAuthorizedSignatoryId()) && isLocked(po)) return po;
        if (enforceLock && isLocked(po) && po.getSignatorySnapshot() != null) {   // an issued PO with NO signatory (legacy) may be given one, once
            throw new NotPermittedException("This PO has been issued; its authorized signatory can no longer be changed.");
        }
        AuthorizedSignatoryEntity s = validateForPo(userId, signatoryId, po.getAuthorizedSignatoryId());
        boolean changed = !signatoryId.equals(po.getAuthorizedSignatoryId());
        writeSnapshot(po, s);
        if (changed) {
            po.setSignatoryAssignedBy(userId);
            po.setSignatoryAssignedAt(LocalDateTime.now());
        }
        freezeIfIssued(po);
        return poRepo.save(po);
    }

    /**
     * Called from every status-changing path just before the PO is saved. The first time a PO leaves
     * Draft (and is not Cancelled) its signatory is frozen. If a PDF already exists the snapshot that
     * produced it is kept as-is; otherwise it is refreshed from the master one last time.
     */
    @Transactional
    public void freezeIfIssued(PurchaseOrderEntity po) {
        if (po == null || po.getSignatoryFrozenAt() != null || po.getAuthorizedSignatoryId() == null) return;
        String st = po.getStatus();
        if (st == null || "Draft".equalsIgnoreCase(st) || "Cancelled".equalsIgnoreCase(st)) return;
        if (po.getPoFileData() == null || po.getPoFileData().length == 0 || po.getSignatorySnapshot() == null) {
            repo.findById(po.getAuthorizedSignatoryId()).ifPresent(s -> writeSnapshot(po, s));
        }
        po.setSignatoryFrozenAt(LocalDateTime.now());
        log.info("Authorized signatory frozen on PO {} (status {})", po.getPoNo(), st);
    }

    /**
     * Fills the server-controlled signatory fields of the document request. Anything the client sent
     * for these fields is discarded — the PDF can only show a real, eligible, snapshotted signatory.
     */
    @Transactional
    public void applyToDocumentRequest(Long userId, PurchaseOrderEntity po, PoDocumentRequest req) {
        if (!isLocked(po) || po.getSignatorySnapshot() == null) {   // legacy issued PO with none: allow the explicit pick
            Long wanted = req.getAuthorizedSignatoryId() != null ? req.getAuthorizedSignatoryId() : po.getAuthorizedSignatoryId();
            if (wanted == null) {
                throw new IllegalArgumentException("Select an Authorized Signatory for this PO before generating the document.");
            }
            AuthorizedSignatoryEntity master = load(wanted);
            if (!Boolean.TRUE.equals(master.getActive())) {
                throw new IllegalArgumentException("The selected Authorized Signatory is inactive. Please choose another.");
            }
            // Re-assign (permission + eligibility checked) when changed; otherwise just re-check eligibility.
            if (!wanted.equals(po.getAuthorizedSignatoryId())) {
                po = assignToPo(userId, po.getId(), wanted);
            } else {
                writeSnapshot(po, master);   // refresh while Draft
                poRepo.save(po);
            }
        } else if (po.getSignatorySnapshot() == null || po.getSignatorySignatureSnapshot() == null) {
            throw new IllegalArgumentException("This PO was issued without an authorized signatory and cannot be regenerated.");
        }
        Map<String, Object> snap = readSnapshot(po);
        req.setAuthorizedSignatoryId(po.getAuthorizedSignatoryId());
        req.setSignatoryName(str(snap.get("fullName")));
        req.setSignatoryTitle(str(snap.get("designation")));
        req.setSignatoryPhone(str(snap.get("mobile")));
        req.setSignatoryEmail(str(snap.get("email")));
        req.setSignatureImage(po.getSignatorySignatureSnapshot());
        req.setCompanyContact("Contact person: " + str(snap.get("fullName")) + "\nEmail ID: " + str(snap.get("email"))
                + "\nPhone: " + str(snap.get("mobile")));
    }

    /** PO's snapshot signature (for the form preview of a locked/assigned PO). */
    @Transactional(readOnly = true)
    public byte[] poSignature(Long userId, Long poId) {
        if (!has(userId, "purchase_orders.view") && !has(userId, P_VIEW) && !has(userId, P_ASSIGN)) {
            throw new NotPermittedException("You do not have permission to view signatures.");
        }
        PurchaseOrderEntity po = poRepo.findById(poId).orElseThrow(() -> new IllegalArgumentException("Purchase order not found"));
        if (po.getSignatorySignatureSnapshot() == null) throw new IllegalArgumentException("No signature on file");
        return po.getSignatorySignatureSnapshot();
    }

    // ───────────────────────── helpers ─────────────────────────

    /** A PO's signatory is locked once frozen, or whenever it is past Draft. */
    public boolean isLocked(PurchaseOrderEntity po) {
        if (po.getSignatoryFrozenAt() != null) return true;
        String st = po.getStatus();
        return st != null && !"Draft".equalsIgnoreCase(st) && !"Cancelled".equalsIgnoreCase(st);
    }

    private void writeSnapshot(PurchaseOrderEntity po, AuthorizedSignatoryEntity s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("fullName", s.getFullName());
        m.put("designation", s.getDesignation());
        m.put("mobile", s.getMobile());
        m.put("email", s.getEmail());
        m.put("signatureContentType", s.getSignatureContentType());
        m.put("snapshotAt", LocalDateTime.now().toString());
        try {
            po.setSignatorySnapshot(MAPPER.writeValueAsString(m));
        } catch (Exception ex) {
            throw new IllegalStateException("Could not snapshot signatory: " + ex.getMessage());
        }
        po.setAuthorizedSignatoryId(s.getId());
        po.setSignatorySignatureSnapshot(s.getSignatureData());
    }

    private Map<String, Object> readSnapshot(PurchaseOrderEntity po) {
        try {
            return MAPPER.readValue(po.getSignatorySnapshot(), new TypeReference<Map<String, Object>>() {});
        } catch (Exception ex) {
            throw new IllegalStateException("Stored signatory snapshot is unreadable: " + ex.getMessage());
        }
    }

    private AuthorizedSignatoryEntity load(Long id) {
        return repo.findById(id).orElseThrow(() -> new IllegalArgumentException("Authorized signatory not found: " + id));
    }

    private void apply(AuthorizedSignatoryEntity e, Map<String, String> f) {
        String desig = trim(f.get("designation")), mobile = trim(f.get("mobile")),
               email = trim(f.get("email"));
        if (isBlank(desig))  throw new IllegalArgumentException("Designation is required");
        if (isBlank(mobile) || !mobile.matches("^\\+?[0-9][0-9 \\-]{6,18}$")) throw new IllegalArgumentException("A valid mobile number is required");
        if (isBlank(email) || !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw new IllegalArgumentException("A valid email address is required");
        e.setDesignation(desig);
        e.setMobile(mobile);
        e.setEmail(email);
    }

    private void applySignature(AuthorizedSignatoryEntity e, MultipartFile file) {
        try {
            if (file.getSize() > MAX_SIGNATURE_BYTES) throw new IllegalArgumentException("Signature image must be under 2 MB");
            byte[] b = file.getBytes();
            String type;
            if (b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') type = "image/png";
            else if (b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) type = "image/jpeg";
            else throw new IllegalArgumentException("Signature must be a PNG, JPG or JPEG image");
            e.setSignatureData(b);
            e.setSignatureContentType(type);
            String n = file.getOriginalFilename();
            e.setSignatureFileName(n == null ? null : n.replaceAll("[^A-Za-z0-9._-]", "_"));
        } catch (IOException ex) {
            throw new IllegalArgumentException("Could not read the signature image");
        }
    }

    /** Safe for JSON — never includes the image bytes. */
    private Map<String, Object> toMap(AuthorizedSignatoryEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("fullName", e.getFullName());
        m.put("designation", e.getDesignation());
        m.put("mobile", e.getMobile());
        m.put("email", e.getEmail());
        m.put("userId", e.getUserId());
        m.put("active", Boolean.TRUE.equals(e.getActive()));
        m.put("hasSignature", e.getSignatureData() != null);
        m.put("signatureFileName", e.getSignatureFileName());
        m.put("createdAt", e.getCreatedAt());
        m.put("updatedAt", e.getUpdatedAt());
        return m;
    }

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
    private static String trim(String s) { return s == null ? null : s.trim(); }
    private static String blankToNull(String s) { return isBlank(s) ? null : s.trim(); }
    private static Long parseLong(String s) { try { return isBlank(s) ? null : Long.valueOf(s.trim()); } catch (NumberFormatException ex) { return null; } }
    private static String str(Object o) { return o == null ? "" : o.toString(); }
}
