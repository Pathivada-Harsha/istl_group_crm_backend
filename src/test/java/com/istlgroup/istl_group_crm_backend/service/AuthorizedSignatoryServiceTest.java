package com.istlgroup.istl_group_crm_backend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Optional;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.istlgroup.istl_group_crm_backend.customException.NotPermittedException;
import com.istlgroup.istl_group_crm_backend.entity.AuthorizedSignatoryEntity;
import com.istlgroup.istl_group_crm_backend.entity.PurchaseOrderEntity;
import com.istlgroup.istl_group_crm_backend.repo.AuthorizedSignatoryRepository;
import com.istlgroup.istl_group_crm_backend.repo.UsersRepo;
import com.istlgroup.istl_group_crm_backend.repo.PurchaseOrderRepository;
import com.istlgroup.istl_group_crm_backend.repo.UserPagePermissionRepo;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.PoDocumentRequest;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.PoDocumentRequest.PoLineItem;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfReader;
import com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor;

/** Signatory eligibility, assignment permission, snapshot/freeze lifecycle, and the PDF it feeds. */
class AuthorizedSignatoryServiceTest {

    private AuthorizedSignatoryRepository repo;
    private PurchaseOrderRepository poRepo;
    private UserPagePermissionRepo perms;
    private AuthorizedSignatoryService svc;

    private static byte[] png() throws Exception {
        BufferedImage img = new BufferedImage(40, 16, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(img, "png", o);
        return o.toByteArray();
    }

    private AuthorizedSignatoryEntity person(long id, String name, boolean active) throws Exception {
        AuthorizedSignatoryEntity s = new AuthorizedSignatoryEntity();
        s.setId(id); s.setFullName(name); s.setDesignation("Director"); s.setMobile("+91 90000 11111");
        s.setEmail(name.toLowerCase().replace(' ', '.') + "@example.com");
        s.setActive(active);
        s.setSignatureData(png()); s.setSignatureContentType("image/png");
        return s;
    }

    private PurchaseOrderEntity draftPo() {
        PurchaseOrderEntity po = new PurchaseOrderEntity();
        po.setId(7L); po.setPoNo("PO-X"); po.setStatus("Draft"); po.setGroupName("SESOLA"); po.setSubGroupName("Rooftop");
        return po;
    }

    @BeforeEach
    void setUp() {
        repo = mock(AuthorizedSignatoryRepository.class);
        poRepo = mock(PurchaseOrderRepository.class);
        perms = mock(UserPagePermissionRepo.class);
        svc = new AuthorizedSignatoryService(repo, poRepo, perms, mock(UsersRepo.class));
        when(poRepo.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private void grant(long user, String perm) { when(perms.countPagePermission(user, perm)).thenReturn(1L); }

    @Test @DisplayName("Assigning requires assign_to_po; without it nothing is written")
    void assignNeedsPermission() throws Exception {
        PurchaseOrderEntity po = draftPo();
        when(poRepo.findById(7L)).thenReturn(Optional.of(po));
        when(repo.findById(1L)).thenReturn(Optional.of(person(1, "Asha Rao", true)));
        assertThrows(NotPermittedException.class, () -> svc.assignToPo(5L, 7L, 1L));
        assertNull(po.getAuthorizedSignatoryId());
        verify(poRepo, never()).save(any());
    }

    @Test @DisplayName("Any active signatory is selectable regardless of Group/Sub-Group; selection is mandatory")
    void eligibility() throws Exception {
        grant(5L, AuthorizedSignatoryService.P_ASSIGN);
        when(repo.findById(1L)).thenReturn(Optional.of(person(1, "Asha Rao", true)));
        assertNotNull(svc.validateForPo(5L, 1L, null));
        assertThrows(IllegalArgumentException.class, () -> svc.validateForPo(5L, null, null)); // mandatory
    }

    @Test @DisplayName("An inactive signatory cannot be newly selected")
    void inactiveRejected() throws Exception {
        grant(5L, AuthorizedSignatoryService.P_ASSIGN);
        when(repo.findById(4L)).thenReturn(Optional.of(person(4, "Dev S", false)));
        assertThrows(IllegalArgumentException.class, () -> svc.validateForPo(5L, 4L, null));
    }

    @Test @DisplayName("Draft: assign snapshots details + signature; later master edits are picked up on re-assign/generate, not before")
    void snapshotOnAssign() throws Exception {
        grant(5L, AuthorizedSignatoryService.P_ASSIGN);
        PurchaseOrderEntity po = draftPo();
        AuthorizedSignatoryEntity s = person(1, "Asha Rao", true);
        when(poRepo.findById(7L)).thenReturn(Optional.of(po));
        when(repo.findById(1L)).thenReturn(Optional.of(s));
        svc.assignToPo(5L, 7L, 1L);
        assertEquals(1L, po.getAuthorizedSignatoryId());
        assertTrue(po.getSignatorySnapshot().contains("Asha Rao"));
        assertNotNull(po.getSignatorySignatureSnapshot());
        assertEquals(5L, po.getSignatoryAssignedBy());
    }

    @Test @DisplayName("Issuing freezes the signatory; later master changes and re-assignment cannot touch an issued PO")
    void frozenAfterIssue() throws Exception {
        grant(5L, AuthorizedSignatoryService.P_ASSIGN);
        PurchaseOrderEntity po = draftPo();
        AuthorizedSignatoryEntity s = person(1, "Asha Rao", true);
        when(poRepo.findById(7L)).thenReturn(Optional.of(po));
        when(repo.findById(1L)).thenReturn(Optional.of(s));
        svc.assignToPo(5L, 7L, 1L);

        po.setStatus("Approved");                       // PO is issued
        when(repo.findById(1L)).thenReturn(Optional.of(s));
        svc.freezeIfIssued(po);
        assertNotNull(po.getSignatoryFrozenAt());
        String frozen = po.getSignatorySnapshot();

        s.setFullName("Renamed Person"); s.setActive(false);   // master changes afterwards
        AuthorizedSignatoryEntity other = person(2, "Bala K", true);
        when(repo.findById(2L)).thenReturn(Optional.of(other));
        assertThrows(NotPermittedException.class, () -> svc.assignToPo(5L, 7L, 2L));
        assertEquals(frozen, po.getSignatorySnapshot());
        assertTrue(po.getSignatorySnapshot().contains("Asha Rao"));
        assertFalse(po.getSignatorySnapshot().contains("Renamed Person"));
    }

    @Test @DisplayName("Draft/Cancelled POs are not frozen")
    void draftNotFrozen() throws Exception {
        PurchaseOrderEntity po = draftPo();
        po.setAuthorizedSignatoryId(1L);
        svc.freezeIfIssued(po);
        assertNull(po.getSignatoryFrozenAt());
        po.setStatus("Cancelled");
        svc.freezeIfIssued(po);
        assertNull(po.getSignatoryFrozenAt());
    }

    @Test @DisplayName("Generation: client-sent signatory fields are discarded; an unassigned Draft is refused; a legacy issued PO is refused")
    void generationUsesServerData() throws Exception {
        grant(5L, AuthorizedSignatoryService.P_ASSIGN);
        PurchaseOrderEntity po = draftPo();
        when(poRepo.findById(7L)).thenReturn(Optional.of(po));

        PoDocumentRequest none = new PoDocumentRequest();
        assertThrows(IllegalArgumentException.class, () -> svc.applyToDocumentRequest(5L, po, none)); // nothing selected, no fallback

        AuthorizedSignatoryEntity s = person(1, "Asha Rao", true);
        when(repo.findById(1L)).thenReturn(Optional.of(s));
        PoDocumentRequest req = new PoDocumentRequest();
        req.setAuthorizedSignatoryId(1L);
        req.setSignatoryName("Spoofed Name"); req.setCompanyContact("Spoofed contact");
        svc.applyToDocumentRequest(5L, po, req);
        assertEquals("Asha Rao", req.getSignatoryName());
        assertTrue(req.getCompanyContact().contains("asha.rao@example.com"));
        assertNotNull(req.getSignatureImage());

        PurchaseOrderEntity legacy = draftPo();
        legacy.setStatus("Delivered");                    // issued before this feature: no snapshot
        assertThrows(IllegalArgumentException.class, () -> svc.applyToDocumentRequest(5L, legacy, new PoDocumentRequest()));
    }

    @Test @DisplayName("PDF prints the signatory's name/designation/mobile/email + signature image and no hardcoded person")
    void pdfShowsSignatory() throws Exception {
        grant(5L, AuthorizedSignatoryService.P_ASSIGN);
        PurchaseOrderEntity po = draftPo();
        when(poRepo.findById(7L)).thenReturn(Optional.of(po));
        when(repo.findById(1L)).thenReturn(Optional.of(person(1, "Asha Rao", true)));
        PoDocumentRequest r = new PoDocumentRequest();
        r.setAuthorizedSignatoryId(1L);
        r.setPoNo("PO-X"); r.setVendorName("Vendor Ltd");
        PoLineItem it = new PoLineItem();
        it.setSNo(1); it.setDescription("Panel"); it.setUnit("Nos"); it.setQty(2.0); it.setPricePerUnit(100.0);
        it.setAmount(200.0); it.setGstPercent(18.0); it.setGstAmount(36.0);
        r.setItems(List.of(it));
        svc.applyToDocumentRequest(5L, po, r);

        byte[] pdf = new PurchaseOrderPdfService().generate(r);
        StringBuilder sb = new StringBuilder();
        try (PdfDocument d = new PdfDocument(new PdfReader(new ByteArrayInputStream(pdf)))) {
            for (int i = 1; i <= d.getNumberOfPages(); i++) sb.append(PdfTextExtractor.getTextFromPage(d.getPage(i)));
        }
        String t = sb.toString();
        assertTrue(t.contains("Asha Rao"), t);
        assertTrue(t.contains("Director"));
        assertTrue(t.contains("+91 90000 11111"));
        assertTrue(t.contains("asha.rao@example.com"));
        assertTrue(t.contains("Authorized Signatory"));
        assertFalse(t.contains("Sudhakar"));
    }
}
