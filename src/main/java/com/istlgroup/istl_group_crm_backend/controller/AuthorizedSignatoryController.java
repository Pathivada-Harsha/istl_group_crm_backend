package com.istlgroup.istl_group_crm_backend.controller;

import java.util.Map;
import java.util.function.Supplier;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.istlgroup.istl_group_crm_backend.customException.NotPermittedException;
import com.istlgroup.istl_group_crm_backend.entity.AuthorizedSignatoryEntity;
import com.istlgroup.istl_group_crm_backend.security.ActingUserId;
import com.istlgroup.istl_group_crm_backend.service.AuthorizedSignatoryService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Procurement → Authorized Signatories. Identity is the session user ({@link ActingUserId}); each
 * service call enforces its own permission, so this layer only maps outcomes to HTTP status codes.
 * Signature images are streamed only from here (session-checked) — there is no public URL.
 */
@RestController
@RequestMapping("/authorized-signatories")
@RequiredArgsConstructor
@Slf4j
public class AuthorizedSignatoryController {

    private final AuthorizedSignatoryService service;

    @GetMapping
    public ResponseEntity<?> list(@ActingUserId Long userId,
                                  @RequestParam(required = false) String q,
                                  @RequestParam(required = false) Boolean active) {
        return run(() -> Map.of("success", true, "data", service.list(userId, q, active)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> get(@ActingUserId Long userId, @PathVariable Long id) {
        return run(() -> Map.of("success", true, "data", service.get(userId, id)));
    }

    /** All active signatories (requires the assign-to-PO permission). */
    @GetMapping("/eligible")
    public ResponseEntity<?> eligible(@ActingUserId Long userId) {
        return run(() -> Map.of("success", true, "data", service.eligible(userId)));
    }

    /** Active CRM users that do not yet have a signatory profile (for the Add modal). */
    @GetMapping("/users")
    public ResponseEntity<?> users(@ActingUserId Long userId, @RequestParam(required = false) Long includeProfileId) {
        return run(() -> Map.of("success", true, "data", service.selectableUsers(userId, includeProfileId)));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> create(@ActingUserId Long userId,
                                    @RequestParam Map<String, String> fields,
                                    @RequestParam(value = "signature", required = false) MultipartFile signature) {
        return run(() -> Map.of("success", true, "message", "Authorized signatory created",
                "data", service.create(userId, fields, signature)));
    }

    @PutMapping(value = "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> update(@ActingUserId Long userId, @PathVariable Long id,
                                    @RequestParam Map<String, String> fields,
                                    @RequestParam(value = "signature", required = false) MultipartFile signature) {
        return run(() -> Map.of("success", true, "message", "Authorized signatory updated",
                "data", service.update(userId, id, fields, signature)));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<?> setStatus(@ActingUserId Long userId, @PathVariable Long id,
                                       @RequestBody Map<String, Object> body) {
        boolean active = Boolean.parseBoolean(String.valueOf(body.get("active")));
        return run(() -> Map.of("success", true, "message", active ? "Activated" : "Deactivated",
                "data", service.setActive(userId, id, active)));
    }

    @GetMapping("/{id}/signature")
    public ResponseEntity<?> signature(@ActingUserId Long userId, @PathVariable Long id) {
        try {
            AuthorizedSignatoryEntity e = service.signatureOf(userId, id);
            return image(e.getSignatureData(), e.getSignatureContentType());
        } catch (NotPermittedException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    /** The signature snapshotted on a PO (what that PO actually prints). */
    @GetMapping("/po/{poId}/signature")
    public ResponseEntity<?> poSignature(@ActingUserId Long userId, @PathVariable Long poId) {
        try {
            byte[] b = service.poSignature(userId, poId);
            String type = (b.length > 3 && (b[0] & 0xFF) == 0xFF) ? "image/jpeg" : "image/png";
            return image(b, type);
        } catch (NotPermittedException ex) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    private ResponseEntity<byte[]> image(byte[] data, String type) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type == null ? "image/png" : type))
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .body(data);
    }

    private ResponseEntity<?> run(Supplier<Map<String, Object>> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (NotPermittedException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("success", false, "message", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        } catch (Exception e) {
            log.error("Authorized signatory request failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "message", "Request failed"));
        }
    }
}
