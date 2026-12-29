package com.istlgroup.istl_group_crm_backend.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

/**
 * Many files per received bill: the bill's original document is listed first as
 * "primary", uploads are added after it, and every file is reached only through its
 * own bill. Runs against the dev DB on an existing bill that has a document, and is
 * rolled back after each test.
 */
@SpringBootTest
@Transactional
class BillAttachmentServiceTest {

    private static final Long USER = 1L;

    @Autowired private BillAttachmentService service;
    @Autowired private BillService billService;
    @Autowired private JdbcTemplate jdbc;

    /** A live bill whose original document is a stored BLOB. */
    private Long billWithPrimary() {
        return jdbc.queryForObject(
                "SELECT id FROM bills WHERE deleted_at IS NULL AND bill_file_data IS NOT NULL ORDER BY id DESC LIMIT 1",
                Long.class);
    }

    /** A different live bill, to prove files don't leak across bills. */
    private Long otherBill(Long notThis) {
        return jdbc.queryForObject(
                "SELECT id FROM bills WHERE deleted_at IS NULL AND id <> ? ORDER BY id DESC LIMIT 1",
                Long.class, notThis);
    }

    private static MockMultipartFile pdf(String name, String body) {
        return new MockMultipartFile("files", name, "application/pdf", body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void uploadsAreListedAfterThePrimaryFile() throws Exception {
        Long bill = billWithPrimary();
        assertEquals(true, service.list(bill).get(0).get("primary"));
        int before = service.list(bill).size();

        service.upload(bill, List.of(pdf("challan.pdf", "A"), pdf("weighbridge.pdf", "B")), USER);

        List<Map<String, Object>> files = service.list(bill);
        assertEquals(before + 2, files.size());
        assertEquals(true, files.get(0).get("primary"));
        assertEquals("challan.pdf", files.get(before).get("fileName"));
        assertEquals("weighbridge.pdf", files.get(before + 1).get("fileName"));
        // The bill reports every document.
        assertEquals(before + 2, billService.getBillById(bill).getFileCount());
        assertTrue(billService.getBillById(bill).getHasFile());
    }

    @Test
    void contentIsServedPerFileAndOnlyThroughItsOwnBill() throws Exception {
        Long bill = billWithPrimary();
        Map<String, Object> saved = service.upload(bill, List.of(pdf("one.pdf", "hello")), USER).get(0);
        String id = String.valueOf(saved.get("id"));

        BillAttachmentService.FileContent fc = service.content(bill, id);
        assertEquals("one.pdf", fc.fileName());
        assertEquals("application/pdf", fc.contentType());
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), fc.data());

        // The primary file is served through the same call.
        assertTrue(service.content(bill, BillAttachmentService.PRIMARY).data().length > 0);

        // Another bill's id with this file's id is "not found".
        Long other = otherBill(bill);
        assertThrows(RuntimeException.class, () -> service.content(other, id));
        assertThrows(RuntimeException.class, () -> service.delete(other, id, USER));
    }

    @Test
    void oneBadFileRejectsTheWholeBatch() throws Exception {
        Long bill = billWithPrimary();
        int before = service.list(bill).size();
        MockMultipartFile exe = new MockMultipartFile("files", "virus.exe", "application/octet-stream", new byte[] {1});
        MockMultipartFile empty = new MockMultipartFile("files", "blank.pdf", "application/pdf", new byte[0]);

        assertThrows(RuntimeException.class, () -> service.upload(bill, List.of(pdf("ok.pdf", "x"), exe), USER));
        assertThrows(RuntimeException.class, () -> service.upload(bill, List.of(empty), USER));
        assertEquals(before, service.list(bill).size());
    }

    @Test
    void deleteRemovesOneFileAndThePrimaryCanBeCleared() throws Exception {
        Long bill = billWithPrimary();
        String id = String.valueOf(service.upload(bill, List.of(pdf("gone.pdf", "x")), USER).get(0).get("id"));
        int before = service.list(bill).size();

        service.delete(bill, id, USER);
        assertEquals(before - 1, service.list(bill).size());
        assertThrows(RuntimeException.class, () -> service.delete(bill, id, USER));

        service.delete(bill, BillAttachmentService.PRIMARY, USER);
        assertTrue(service.list(bill).stream().noneMatch(m -> Boolean.TRUE.equals(m.get("primary"))));
    }
}
