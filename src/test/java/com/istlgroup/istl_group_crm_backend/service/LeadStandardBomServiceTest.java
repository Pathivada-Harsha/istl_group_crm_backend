package com.istlgroup.istl_group_crm_backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import com.istlgroup.istl_group_crm_backend.customException.CustomException;
import com.istlgroup.istl_group_crm_backend.entity.LeadBomTemplateItemEntity;
import com.istlgroup.istl_group_crm_backend.entity.LeadScopeTemplateEntity;
import com.istlgroup.istl_group_crm_backend.entity.LeadStandardBomEntity;
import com.istlgroup.istl_group_crm_backend.repo.LeadScopeTemplateRepo;
import com.istlgroup.istl_group_crm_backend.repo.LeadStandardBomRepo;
import com.istlgroup.istl_group_crm_backend.util.CapacityUtil;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.StandardBomCreateRequest;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.StandardBomLineRequest;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.StandardBomSaveRequest;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.TemplateBomLineRequest;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.TemplateBomLinesRequest;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.TemplateHeaderRequest;

/**
 * Standard BOMs by capacity: create (empty / from the formula / from another capacity),
 * save (version bump, rate dating), exact-capacity matching and the copy-status notice.
 * Runs against the dev DB and is rolled back after each test, like LeadAdminServiceTest.
 *
 * <p>The template's formula is one line of 2 panels per kW at ₹1,000.
 */
@SpringBootTest
@Transactional
class LeadStandardBomServiceTest {

    private static final Long USER = 1L;
    private static final String TYPE = "ZZ_TEST_STANDARD_BOM_TYPE";

    @Autowired private LeadStandardBomService service;
    @Autowired private LeadAdminService admin;
    @Autowired private LeadScopeTemplateRepo templateRepo;
    @Autowired private LeadStandardBomRepo standardRepo;

    private Long createTemplate() throws Exception {
        TemplateHeaderRequest h = new TemplateHeaderRequest();
        h.setProjectType(TYPE);
        h.setName("Standard BOM test");
        h.setIsActive(true);
        Long id = (Long) admin.createTemplate(h, USER).get("id");

        TemplateBomLineRequest b = new TemplateBomLineRequest();
        b.setItemName("PV Module");
        b.setUnit("Nos");
        b.setBasis(LeadBomTemplateItemEntity.BASIS_PER_KW);
        b.setBasisValue(new BigDecimal("2"));
        b.setDefaultUnitRate(new BigDecimal("1000"));
        TemplateBomLinesRequest req = new TemplateBomLinesRequest();
        req.setLines(List.of(b));
        admin.saveBomLines(id, req, USER);
        return id;
    }

    private Map<String, Object> create(Long templateId, String kw, String copyFrom, Long sourceId) throws Exception {
        StandardBomCreateRequest r = new StandardBomCreateRequest();
        r.setCapacityKw(new BigDecimal(kw));
        r.setCopyFrom(copyFrom);
        r.setCopyFromStandardBomId(sourceId);
        return service.create(templateId, r, USER);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> lines(Map<String, Object> sb) {
        return (List<Map<String, Object>>) sb.get("lines");
    }

    private static BigDecimal dec(Object o) {
        return new BigDecimal(String.valueOf(o));
    }

    /** The lines as a save request, unchanged — what the editor sends back. */
    private static List<StandardBomLineRequest> asRequests(Map<String, Object> sb) {
        List<StandardBomLineRequest> out = new ArrayList<>();
        for (Map<String, Object> l : lines(sb)) {
            StandardBomLineRequest r = new StandardBomLineRequest();
            r.setId(((Number) l.get("id")).longValue());
            r.setItemName((String) l.get("itemName"));
            r.setUnit((String) l.get("unit"));
            r.setQuantity(dec(l.get("quantity")));
            r.setUnitRate(dec(l.get("unitRate")));
            out.add(r);
        }
        return out;
    }

    private LeadScopeTemplateEntity template(Long id) {
        return templateRepo.findById(id).orElseThrow();
    }

    @Test
    void fromFormulaFreezesTheFormulaResultForThatCapacity() throws Exception {
        Long t = createTemplate();
        Map<String, Object> sb = create(t, "5", "FORMULA", null);

        assertEquals(1, lines(sb).size());
        Map<String, Object> l = lines(sb).get(0);
        assertEquals(0, dec(l.get("quantity")).compareTo(new BigDecimal("10")));   // 2 per kW × 5 kW
        assertEquals(0, dec(l.get("unitRate")).compareTo(new BigDecimal("1000")));
        assertEquals(0, dec(sb.get("totalValue")).compareTo(new BigDecimal("10000")));
        assertEquals(1, sb.get("version"));
    }

    @Test
    void aCapacityCanOnlyHaveOneLiveStandard() throws Exception {
        Long t = createTemplate();
        create(t, "5", "NONE", null);
        // 5.000 is the same capacity as 5.
        assertThrows(CustomException.class, () -> create(t, "5.000", "NONE", null));
        assertThrows(CustomException.class, () -> create(t, "0", "NONE", null));
        assertThrows(CustomException.class, () -> create(t, "1.2345", "NONE", null));
    }

    @Test
    void copyOfAnotherCapacityKeepsItsLines() throws Exception {
        Long t = createTemplate();
        Map<String, Object> five = create(t, "5", "FORMULA", null);
        Map<String, Object> ten = create(t, "10", "STANDARD", ((Number) five.get("id")).longValue());

        assertEquals(1, lines(ten).size());
        assertEquals(0, dec(lines(ten).get(0).get("quantity")).compareTo(new BigDecimal("10")));
        assertEquals(0, dec(ten.get("totalValue")).compareTo(new BigDecimal("10000")));
    }

    @Test
    void saveBumpsTheVersionAndDatesOnlyAChangedRate() throws Exception {
        Long t = createTemplate();
        Map<String, Object> sb = create(t, "5", "FORMULA", null);
        Long sbId = ((Number) sb.get("id")).longValue();
        Object rateDate = lines(sb).get(0).get("rateUpdatedAt");

        // Unchanged rate: the date it was entered on survives the save.
        StandardBomSaveRequest same = new StandardBomSaveRequest();
        same.setLines(asRequests(sb));
        Map<String, Object> v2 = service.save(t, sbId, same, USER);
        assertEquals(2, v2.get("version"));
        assertEquals(rateDate, lines(v2).get(0).get("rateUpdatedAt"));

        // New rate: dated now, and the total follows it.
        List<StandardBomLineRequest> changed = asRequests(v2);
        changed.get(0).setUnitRate(new BigDecimal("1200"));
        StandardBomSaveRequest req = new StandardBomSaveRequest();
        req.setLines(changed);
        Map<String, Object> v3 = service.save(t, sbId, req, USER);
        assertEquals(3, v3.get("version"));
        assertEquals(0, dec(v3.get("totalValue")).compareTo(new BigDecimal("12000")));
        assertNotEquals(rateDate, lines(v3).get(0).get("rateUpdatedAt"));
    }

    @Test
    void saveRejectsALineWithoutQuantityOrRate() throws Exception {
        Long t = createTemplate();
        Map<String, Object> sb = create(t, "5", "FORMULA", null);
        Long sbId = ((Number) sb.get("id")).longValue();

        List<StandardBomLineRequest> noQty = asRequests(sb);
        noQty.get(0).setQuantity(null);
        StandardBomSaveRequest req = new StandardBomSaveRequest();
        req.setLines(noQty);
        assertThrows(CustomException.class, () -> service.save(t, sbId, req, USER));

        List<StandardBomLineRequest> negativeRate = asRequests(sb);
        negativeRate.get(0).setUnitRate(new BigDecimal("-1"));
        req.setLines(negativeRate);
        assertThrows(CustomException.class, () -> service.save(t, sbId, req, USER));
    }

    @Test
    void matchIsExactCapacityInKwOnly() throws Exception {
        Long t = createTemplate();
        create(t, "1000", "FORMULA", null);
        LeadScopeTemplateEntity tpl = template(t);

        assertTrue(service.match(tpl, CapacityUtil.parse("1000", "kW", TYPE)).isPresent());
        // 1 MW is 1000 kW.
        assertTrue(service.match(tpl, CapacityUtil.parse("1", "MW", TYPE)).isPresent());
        // No nearest-capacity fallback: anything else uses the formula.
        assertFalse(service.match(tpl, CapacityUtil.parse("999", "kW", TYPE)).isPresent());
        assertFalse(service.match(tpl, CapacityUtil.parse(null, null, TYPE)).isPresent());
    }

    @Test
    void suggestionLinesAreFixedAndCarryNoBasis() throws Exception {
        Long t = createTemplate();
        create(t, "5", "FORMULA", null);
        LeadStandardBomEntity sb = service.match(template(t), CapacityUtil.parse("5", "kW", TYPE)).orElseThrow();

        List<Map<String, Object>> out = service.suggestionBomLines(sb);
        assertEquals(1, out.size());
        assertEquals(null, out.get(0).get("basis"));          // never re-sized on the lead
        assertEquals(0, dec(out.get(0).get("quantity")).compareTo(new BigDecimal("10")));
        // No capacity-specific scope → the template's scope is used.
        assertTrue(service.suggestionScope(sb).isEmpty());
    }

    @Test
    void copyStatusSaysWhenALeadsCopyIsOutdatedOrDeleted() throws Exception {
        Long t = createTemplate();
        Map<String, Object> sb = create(t, "5", "FORMULA", null);
        Long sbId = ((Number) sb.get("id")).longValue();

        assertEquals(false, service.copyStatus(sbId, 1).get("outdated"));

        StandardBomSaveRequest req = new StandardBomSaveRequest();
        req.setLines(asRequests(sb));
        service.save(t, sbId, req, USER);
        assertEquals(true, service.copyStatus(sbId, 1).get("outdated"));

        service.delete(t, sbId);
        assertEquals(true, service.copyStatus(sbId, 1).get("deleted"));
        assertTrue(standardRepo.findByIdAndDeletedAtIsNull(sbId).isEmpty());
        // A deleted standard frees its capacity for a new one.
        create(t, "5", "NONE", null);
    }
}
