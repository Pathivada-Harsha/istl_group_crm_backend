package com.istlgroup.istl_group_crm_backend.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.istlgroup.istl_group_crm_backend.customException.CustomException;
import com.istlgroup.istl_group_crm_backend.entity.LeadBomTemplateItemEntity;
import com.istlgroup.istl_group_crm_backend.entity.LeadScopeTemplateEntity;
import com.istlgroup.istl_group_crm_backend.entity.LeadScopeTemplateItemEntity;
import com.istlgroup.istl_group_crm_backend.entity.LeadStandardBomEntity;
import com.istlgroup.istl_group_crm_backend.entity.LeadStandardBomItemEntity;
import com.istlgroup.istl_group_crm_backend.entity.LeadStandardBomScopeItemEntity;
import com.istlgroup.istl_group_crm_backend.repo.LeadBomTemplateItemRepo;
import com.istlgroup.istl_group_crm_backend.repo.LeadScopeTemplateRepo;
import com.istlgroup.istl_group_crm_backend.repo.LeadStandardBomItemRepo;
import com.istlgroup.istl_group_crm_backend.repo.LeadStandardBomRepo;
import com.istlgroup.istl_group_crm_backend.repo.LeadStandardBomScopeItemRepo;
import com.istlgroup.istl_group_crm_backend.repo.UsersRepo;
import com.istlgroup.istl_group_crm_backend.service.scope.ScopeSubItems;
import com.istlgroup.istl_group_crm_backend.util.CapacityUtil.CapacityInfo;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.StandardBomCreateRequest;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.StandardBomLineRequest;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.StandardBomSaveRequest;
import com.istlgroup.istl_group_crm_backend.wrapperClasses.LeadTemplateWrapper.TemplateScopeLineRequest;

import lombok.RequiredArgsConstructor;

/**
 * Standard BOMs by capacity: a fixed, ready-made BOM (and optionally scope) for one
 * exact capacity of a project-type template.
 *
 * <p>Two halves:
 * <ul>
 *   <li>Admin CRUD behind the Templates screen ({@code /admin/lead-templates/{id}/standard-boms}).
 *       Every save bumps {@code version} and records {@code updated_by}, like the templates.</li>
 *   <li>The Suggest side: {@link #match} finds the standard for an exact capacity, and
 *       {@link #suggestionBomLines} / {@link #suggestionScope} turn it into the same line
 *       shapes the formula template produces, so the lead and project tabs need no second
 *       renderer. The lead or project saves a COPY; nothing here is ever re-applied.</li>
 * </ul>
 *
 * <p>A standard BOM is reached only through its own template — {@link #requireStandard}
 * treats an id that belongs to another template as "not found".
 */
@Service
@RequiredArgsConstructor
public class LeadStandardBomService {

    public static final String COPY_NONE = "NONE";
    public static final String COPY_FORMULA = "FORMULA";
    public static final String COPY_STANDARD = "STANDARD";

    /** A rate older than this is flagged on the Templates screen. */
    static final int STALE_RATE_DAYS = 90;

    private static final BigDecimal MAX_CAPACITY_KW = new BigDecimal("999999999.999");
    private static final BigDecimal MAX_QTY = new BigDecimal("99999999999999.9999");
    private static final BigDecimal MAX_RATE = new BigDecimal("9999999999999999.99");

    private final LeadScopeTemplateRepo templateRepo;
    private final LeadBomTemplateItemRepo templateBomRepo;
    private final LeadStandardBomRepo standardRepo;
    private final LeadStandardBomItemRepo itemRepo;
    private final LeadStandardBomScopeItemRepo scopeItemRepo;
    private final LeadAdminService leadAdminService;
    private final ScopeTemplateExpander expander;
    private final LeadSuggestionEngine suggestionEngine;
    private final ScopeSubItems scopeSubItems;
    private final UsersRepo usersRepo;

    // ── Admin: read ─────────────────────────────────────────────────────────────

    /** Every live capacity of a template, smallest first, with totals and price age. */
    public List<Map<String, Object>> list(Long templateId) throws CustomException {
        requireTemplate(templateId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (LeadStandardBomEntity sb : standardRepo.findByTemplateIdAndDeletedAtIsNullOrderByCapacityKwAsc(templateId)) {
            out.add(headerMap(sb, itemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(sb.getId()),
                    scopeItemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(sb.getId()).size()));
        }
        return out;
    }

    /** One capacity with its lines and capacity-specific scope — what the editor loads. */
    public Map<String, Object> get(Long templateId, Long standardBomId) throws CustomException {
        LeadStandardBomEntity sb = requireStandard(templateId, standardBomId);
        return fullMap(sb);
    }

    // ── Admin: write ────────────────────────────────────────────────────────────

    @Transactional
    public Map<String, Object> create(Long templateId, StandardBomCreateRequest body, Long userId)
            throws CustomException {
        LeadScopeTemplateEntity t = requireTemplate(templateId);
        BigDecimal capacity = validCapacity(body.getCapacityKw());
        if (standardRepo.findFirstByTemplateIdAndCapacityKwAndDeletedAtIsNull(templateId, capacity).isPresent()) {
            throw new CustomException("A standard BOM for " + kw(capacity) + " already exists for this template.");
        }
        String copyFrom = body.getCopyFrom() == null || body.getCopyFrom().isBlank()
                ? COPY_NONE : body.getCopyFrom().trim().toUpperCase();
        LeadStandardBomEntity source = null;
        if (COPY_STANDARD.equals(copyFrom)) {
            if (body.getCopyFromStandardBomId() == null) {
                throw new CustomException("Pick the capacity to copy from.");
            }
            source = requireStandard(templateId, body.getCopyFromStandardBomId());
        } else if (!COPY_NONE.equals(copyFrom) && !COPY_FORMULA.equals(copyFrom)) {
            throw new CustomException("Invalid copy option: " + body.getCopyFrom());
        }

        LeadStandardBomEntity sb = new LeadStandardBomEntity();
        sb.setTemplateId(templateId);
        sb.setProjectType(t.getProjectType());
        sb.setCapacityKw(capacity);
        sb.setNotes(limit(body.getNotes(), 500, "Notes"));
        sb.setVersion(1);
        sb.setCreatedBy(userId);
        sb.setUpdatedBy(userId);
        sb = standardRepo.save(sb);

        if (COPY_FORMULA.equals(copyFrom)) copyFormula(t, sb, userId);
        else if (source != null) copyStandard(source, sb, userId);
        return fullMap(sb);
    }

    /** Whole-list replace of the lines and the capacity-specific scope; bumps the version. */
    @Transactional
    public Map<String, Object> save(Long templateId, Long standardBomId, StandardBomSaveRequest body, Long userId)
            throws CustomException {
        LeadStandardBomEntity sb = requireStandard(templateId, standardBomId);
        List<StandardBomLineRequest> lines = body.getLines() != null ? body.getLines() : List.of();
        List<TemplateScopeLineRequest> scope = body.getScopeItems() != null ? body.getScopeItems() : List.of();

        // Validate everything before any write, so a bad line 7 never leaves 1-6 saved.
        for (int i = 0; i < lines.size(); i++) validateLine(i + 1, lines.get(i));
        for (TemplateScopeLineRequest r : scope) {
            if (r.getActivity() == null || r.getActivity().isBlank()) {
                throw new CustomException("Every scope line needs an activity");
            }
            limit(r.getActivity(), 500, "Scope activity");
            limit(r.getCategory(), 50, "Scope category");
            limit(r.getUnit(), 50, "Scope unit");
            limit(r.getNotes(), 500, "Scope notes");
        }
        leadAdminService.normaliseScopeWeights(scope);
        List<String> subJsonByIndex = new ArrayList<>(scope.size());
        for (TemplateScopeLineRequest r : scope) {
            scopeSubItems.normaliseWeights(r.getActivity().trim(), r.getSubItems());
            subJsonByIndex.add(scopeSubItems.serialise(r.getSubItems()));
        }
        sb.setNotes(limit(body.getNotes(), 500, "Notes"));

        // Lines: upsert by id so an unchanged rate keeps the date it was entered on.
        LocalDateTime now = LocalDateTime.now();
        List<LeadStandardBomItemEntity> existing = itemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(sb.getId());
        Map<Long, LeadStandardBomItemEntity> byId = new LinkedHashMap<>();
        for (LeadStandardBomItemEntity e : existing) byId.put(e.getId(), e);
        Set<Long> kept = new HashSet<>();
        int seq = 1;
        for (StandardBomLineRequest r : lines) {
            LeadStandardBomItemEntity e = r.getId() != null ? byId.get(r.getId()) : null;
            if (e == null) {
                e = new LeadStandardBomItemEntity();
                e.setStandardBomId(sb.getId());
                e.setCreatedBy(userId);
            }
            BigDecimal rate = r.getUnitRate().setScale(2, RoundingMode.HALF_UP);
            if (e.getUnitRate() == null || e.getUnitRate().compareTo(rate) != 0 || e.getRateUpdatedAt() == null) {
                e.setRateUpdatedAt(now);
            }
            e.setSeqNo(seq++);
            e.setScopeActivity(blankToNull(r.getScopeActivity()));
            e.setCategory(blankToNull(r.getCategory()));
            e.setItemName(r.getItemName().trim());
            e.setMatchKey(suggestionEngine.normalize(r.getItemName()));
            e.setBomItemId(r.getBomItemId());
            e.setVariantId(r.getBomItemId() == null ? null : r.getVariantId());
            e.setMake(blankToNull(r.getMake()));
            e.setSpecification(r.getSpecification());
            e.setUnit(blankToNull(r.getUnit()));
            e.setQuantity(r.getQuantity());
            e.setUnitRate(rate);
            e.setNotes(blankToNull(r.getNotes()));
            kept.add(itemRepo.save(e).getId());
        }
        List<LeadStandardBomItemEntity> removed = new ArrayList<>();
        for (LeadStandardBomItemEntity e : existing) if (!kept.contains(e.getId())) removed.add(e);
        itemRepo.deleteAll(removed);

        // Scope: plain replace — nothing on a scope line carries history worth keeping.
        scopeItemRepo.deleteAll(scopeItemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(sb.getId()));
        for (int i = 0; i < scope.size(); i++) {
            TemplateScopeLineRequest r = scope.get(i);
            LeadStandardBomScopeItemEntity s = new LeadStandardBomScopeItemEntity();
            s.setStandardBomId(sb.getId());
            s.setSeqNo(i + 1);
            s.setActivity(r.getActivity().trim());
            s.setCategory(blankToNull(r.getCategory()));
            s.setSpecification(r.getSpecification());
            s.setUnit(blankToNull(r.getUnit()));
            s.setWeightPct(r.getWeightPct());
            s.setWeightManual(Boolean.TRUE.equals(r.getWeightManual()));
            s.setNotes(blankToNull(r.getNotes()));
            s.setSubItems(subJsonByIndex.get(i));
            s.setCreatedBy(userId);
            scopeItemRepo.save(s);
        }

        sb.setVersion((sb.getVersion() == null ? 1 : sb.getVersion()) + 1);
        sb.setUpdatedBy(userId);
        standardRepo.save(sb);
        return fullMap(sb);
    }

    /** Soft delete. Leads and projects already copied from it keep their copy. */
    @Transactional
    public void delete(Long templateId, Long standardBomId) throws CustomException {
        LeadStandardBomEntity sb = requireStandard(templateId, standardBomId);
        sb.setDeletedAt(LocalDateTime.now());
        standardRepo.save(sb);
    }

    // ── Suggest ─────────────────────────────────────────────────────────────────

    /**
     * The live standard BOM of {@code template} for exactly this capacity, if any. Only a
     * power capacity can match — standard BOMs are kept in kW, and CapacityUtil has already
     * turned "5 kWp" into 5 and "1 MW" into 1000.
     */
    public Optional<LeadStandardBomEntity> match(LeadScopeTemplateEntity template, CapacityInfo cap) {
        if (template == null || cap == null || !cap.isUsable() || !cap.powerBased()) return Optional.empty();
        return standardRepo.findFirstByTemplateIdAndCapacityKwAndDeletedAtIsNull(template.getId(), cap.scaleBase());
    }

    /**
     * The standard's lines in the suggestion shape the formula template produces. No
     * basis: a fixed quantity is never recalculated on the lead or project.
     */
    public List<Map<String, Object>> suggestionBomLines(LeadStandardBomEntity sb) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (LeadStandardBomItemEntity e : itemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(sb.getId())) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("scopeActivity", e.getScopeActivity());
            m.put("category", e.getCategory());
            m.put("itemName", e.getItemName());
            m.put("make", e.getMake());
            m.put("specification", e.getSpecification());
            m.put("unit", e.getUnit());
            m.put("quantity", e.getQuantity());
            m.put("unitRate", e.getUnitRate());
            m.put("notes", e.getNotes());
            m.put("flags", new ArrayList<>());
            m.put("review", e.getQuantity() == null);
            m.put("basis", null);
            m.put("basisValue", null);
            m.put("stepValue", null);
            m.put("siteVisitField", null);
            m.put("driverAttr", null);
            if (e.getBomItemId() != null) {
                m.put("bomItemId", e.getBomItemId());
                m.put("variants", expander.variantChoicesFor(e.getBomItemId()));
                m.put("defaultVariantId", e.getVariantId());
                m.put("variantId", e.getVariantId());
            }
            out.add(m);
        }
        return out;
    }

    /**
     * The standard's capacity-specific scope in the suggestion shape, or an empty list
     * when it has none — the caller then uses the template's scope as before.
     */
    public List<Map<String, Object>> suggestionScope(LeadStandardBomEntity sb) {
        List<LeadStandardBomScopeItemEntity> rows = scopeItemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(sb.getId());
        if (rows.isEmpty()) return new ArrayList<>();
        // Same expansion as a template's scope lines, so the two can never drift apart.
        List<LeadScopeTemplateItemEntity> asTemplate = new ArrayList<>();
        List<String> subJson = new ArrayList<>();
        for (LeadStandardBomScopeItemEntity s : rows) {
            LeadScopeTemplateItemEntity t = new LeadScopeTemplateItemEntity();
            t.setActivity(s.getActivity());
            t.setCategory(s.getCategory());
            t.setSpecification(s.getSpecification());
            t.setUnit(s.getUnit());
            t.setWeightPct(s.getWeightPct());
            asTemplate.add(t);
            subJson.add(s.getSubItems());
        }
        List<Map<String, Object>> scope = suggestionEngine.expandTemplateScope(asTemplate);
        scopeSubItems.attachTo(scope, subJson);
        return scope;
    }

    /** The response fields that tell the tabs a standard BOM was used, and which one. */
    public void putSource(Map<String, Object> data, LeadStandardBomEntity sb, boolean scopeFromStandard) {
        data.put("standardBomId", sb.getId());
        data.put("standardBomVersion", sb.getVersion() == null ? 1 : sb.getVersion());
        data.put("standardCapacityKw", plain(sb.getCapacityKw()));
        data.put("scopeFromStandard", scopeFromStandard);
    }

    /**
     * Whether a lead's lines copied from standard BOM {@code standardBomId} at
     * {@code savedVersion} are behind the standard as it is today — for the
     * "saved from version X" notice. Null when there is nothing to say.
     */
    public Map<String, Object> copyStatus(Long standardBomId, Integer savedVersion) {
        if (standardBomId == null) return null;
        LeadStandardBomEntity sb = standardRepo.findById(standardBomId).orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("standardBomId", standardBomId);
        m.put("savedVersion", savedVersion);
        if (sb == null) {
            m.put("deleted", true);
            m.put("outdated", false);
            return m;
        }
        Integer current = sb.getVersion() == null ? 1 : sb.getVersion();
        m.put("capacityKw", plain(sb.getCapacityKw()));
        m.put("currentVersion", current);
        m.put("deleted", sb.getDeletedAt() != null);
        m.put("outdated", sb.getDeletedAt() == null && savedVersion != null && savedVersion < current);
        return m;
    }

    // ── Copying ─────────────────────────────────────────────────────────────────

    /**
     * Starts the standard from the template's formula result at this capacity. No
     * site visit exists here, so a FROM_SITE_VISIT line comes out blank for the admin
     * to fill. Each rate is dated by the template line it came from.
     */
    private void copyFormula(LeadScopeTemplateEntity t, LeadStandardBomEntity sb, Long userId) {
        BigDecimal kw = sb.getCapacityKw();
        CapacityInfo cap = new CapacityInfo(kw, "kW", kw, true);
        List<Map<String, Object>> warnings = new ArrayList<>();
        ScopeTemplateExpander.TemplateExpansion ex =
                expander.expandTemplate(t, cap, Map.of(), false, true, warnings);
        // expandTemplate's lines are 1:1 and in order with the template's live lines.
        List<LeadBomTemplateItemEntity> tplLines =
                templateBomRepo.findByTemplateIdAndDeletedAtIsNullOrderBySeqNoAscIdAsc(t.getId());
        int seq = 1;
        for (int i = 0; i < ex.bomLines.size(); i++) {
            Map<String, Object> l = ex.bomLines.get(i);
            LeadBomTemplateItemEntity src = i < tplLines.size() ? tplLines.get(i) : null;
            LeadStandardBomItemEntity e = new LeadStandardBomItemEntity();
            e.setStandardBomId(sb.getId());
            e.setSeqNo(seq++);
            e.setScopeActivity(str(l.get("scopeActivity")));
            e.setCategory(str(l.get("category")));
            e.setItemName(str(l.get("itemName")));
            e.setMatchKey(suggestionEngine.normalize(e.getItemName()));
            e.setBomItemId(l.get("bomItemId") instanceof Number n ? n.longValue() : null);
            e.setVariantId(l.get("variantId") instanceof Number n ? n.longValue() : null);
            e.setMake(str(l.get("make")));
            e.setSpecification(str(l.get("specification")));
            e.setUnit(str(l.get("unit")));
            BigDecimal qty = l.get("quantity") instanceof BigDecimal q ? q.setScale(4, RoundingMode.HALF_UP) : null;
            e.setQuantity(qty);
            BigDecimal rate = l.get("unitRate") instanceof BigDecimal r ? r : null;
            e.setUnitRate(rate);
            e.setRateUpdatedAt(rate == null ? null
                    : (src != null && src.getUpdatedAt() != null ? src.getUpdatedAt() : LocalDateTime.now()));
            e.setNotes(src == null ? null : src.getNotes());
            e.setCreatedBy(userId);
            itemRepo.save(e);
        }
    }

    /** Copies another capacity's lines and scope; each rate keeps the date it was entered on. */
    private void copyStandard(LeadStandardBomEntity source, LeadStandardBomEntity sb, Long userId) {
        for (LeadStandardBomItemEntity s : itemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(source.getId())) {
            LeadStandardBomItemEntity e = new LeadStandardBomItemEntity();
            e.setStandardBomId(sb.getId());
            e.setSeqNo(s.getSeqNo());
            e.setScopeActivity(s.getScopeActivity());
            e.setCategory(s.getCategory());
            e.setItemName(s.getItemName());
            e.setMatchKey(s.getMatchKey());
            e.setBomItemId(s.getBomItemId());
            e.setVariantId(s.getVariantId());
            e.setMake(s.getMake());
            e.setSpecification(s.getSpecification());
            e.setUnit(s.getUnit());
            e.setQuantity(s.getQuantity());
            e.setUnitRate(s.getUnitRate());
            e.setRateUpdatedAt(s.getRateUpdatedAt());
            e.setNotes(s.getNotes());
            e.setCreatedBy(userId);
            itemRepo.save(e);
        }
        for (LeadStandardBomScopeItemEntity s : scopeItemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(source.getId())) {
            LeadStandardBomScopeItemEntity c = new LeadStandardBomScopeItemEntity();
            c.setStandardBomId(sb.getId());
            c.setSeqNo(s.getSeqNo());
            c.setActivity(s.getActivity());
            c.setCategory(s.getCategory());
            c.setSpecification(s.getSpecification());
            c.setUnit(s.getUnit());
            c.setWeightPct(s.getWeightPct());
            c.setWeightManual(s.getWeightManual());
            c.setNotes(s.getNotes());
            c.setSubItems(s.getSubItems());
            c.setCreatedBy(userId);
            scopeItemRepo.save(c);
        }
    }

    // ── Validation ──────────────────────────────────────────────────────────────

    private BigDecimal validCapacity(BigDecimal v) throws CustomException {
        if (v == null) throw new CustomException("Capacity (kW) is required.");
        if (v.signum() <= 0) throw new CustomException("Capacity must be above 0 kW.");
        if (v.compareTo(MAX_CAPACITY_KW) > 0) throw new CustomException("Capacity is too large.");
        BigDecimal s = v.stripTrailingZeros();
        if (s.scale() > 3) throw new CustomException("Capacity can have at most 3 decimal places.");
        return v.setScale(3, RoundingMode.UNNECESSARY);
    }

    private void validateLine(int n, StandardBomLineRequest r) throws CustomException {
        if (r.getItemName() == null || r.getItemName().isBlank()) {
            throw new CustomException("Line " + n + ": item is required.");
        }
        String name = "Line " + n + " \"" + r.getItemName().trim() + "\"";
        if (r.getItemName().trim().length() > 300) throw new CustomException(name + ": item name is longer than 300 characters.");
        if (r.getQuantity() == null) throw new CustomException(name + ": quantity is required.");
        if (r.getQuantity().signum() < 0) throw new CustomException(name + ": quantity cannot be negative.");
        if (r.getQuantity().compareTo(MAX_QTY) > 0) throw new CustomException(name + ": quantity is too large.");
        if (r.getUnitRate() == null) throw new CustomException(name + ": unit rate is required.");
        if (r.getUnitRate().signum() < 0) throw new CustomException(name + ": unit rate cannot be negative.");
        if (r.getUnitRate().compareTo(MAX_RATE) > 0) throw new CustomException(name + ": unit rate is too large.");
        limit(r.getScopeActivity(), 500, name + ": scope activity");
        limit(r.getCategory(), 100, name + ": category");
        limit(r.getMake(), 150, name + ": make");
        limit(r.getUnit(), 50, name + ": unit");
        limit(r.getNotes(), 500, name + ": notes");
    }

    private static String limit(String s, int max, String label) throws CustomException {
        if (s != null && s.trim().length() > max) {
            throw new CustomException(label + " is longer than " + max + " characters.");
        }
        return blankToNull(s);
    }

    // ── Lookups ─────────────────────────────────────────────────────────────────

    private LeadScopeTemplateEntity requireTemplate(Long templateId) throws CustomException {
        return templateRepo.findByIdAndDeletedAtIsNull(templateId)
                .orElseThrow(() -> new CustomException("Template not found"));
    }

    /** A live standard BOM that belongs to {@code templateId} — anything else is "not found". */
    private LeadStandardBomEntity requireStandard(Long templateId, Long standardBomId) throws CustomException {
        requireTemplate(templateId);
        return standardRepo.findByIdAndDeletedAtIsNull(standardBomId)
                .filter(sb -> templateId.equals(sb.getTemplateId()))
                .orElseThrow(() -> new CustomException("Standard BOM not found"));
    }

    // ── Response shapes ─────────────────────────────────────────────────────────

    private Map<String, Object> fullMap(LeadStandardBomEntity sb) {
        List<LeadStandardBomItemEntity> items = itemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(sb.getId());
        List<LeadStandardBomScopeItemEntity> scope = scopeItemRepo.findByStandardBomIdOrderBySeqNoAscIdAsc(sb.getId());
        Map<String, Object> m = headerMap(sb, items, scope.size());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (LeadStandardBomItemEntity e : items) lines.add(lineMap(e));
        List<Map<String, Object>> scopeLines = new ArrayList<>();
        for (LeadStandardBomScopeItemEntity s : scope) scopeLines.add(scopeLineMap(s));
        m.put("lines", lines);
        m.put("scopeItems", scopeLines);
        return m;
    }

    private Map<String, Object> headerMap(LeadStandardBomEntity sb, List<LeadStandardBomItemEntity> items, int scopeCount) {
        BigDecimal total = BigDecimal.ZERO;
        LocalDateTime oldestRate = null;
        int unsized = 0, unpriced = 0;
        for (LeadStandardBomItemEntity e : items) {
            if (e.getQuantity() == null) unsized++;
            if (e.getUnitRate() == null) unpriced++;
            if (e.getQuantity() != null && e.getUnitRate() != null) total = total.add(e.getQuantity().multiply(e.getUnitRate()));
            if (e.getUnitRate() != null && e.getRateUpdatedAt() != null
                    && (oldestRate == null || e.getRateUpdatedAt().isBefore(oldestRate))) {
                oldestRate = e.getRateUpdatedAt();
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", sb.getId());
        m.put("templateId", sb.getTemplateId());
        m.put("projectType", sb.getProjectType());
        m.put("capacityKw", plain(sb.getCapacityKw()));
        m.put("notes", sb.getNotes());
        m.put("version", sb.getVersion() == null ? 1 : sb.getVersion());
        m.put("updatedBy", sb.getUpdatedBy());
        m.put("updatedByName", userName(sb.getUpdatedBy()));
        m.put("updatedAt", sb.getUpdatedAt());
        m.put("lineCount", items.size());
        m.put("scopeLineCount", scopeCount);
        m.put("unsizedLineCount", unsized);
        m.put("unpricedLineCount", unpriced);
        m.put("totalValue", total.setScale(2, RoundingMode.HALF_UP));
        // The OLDEST rate is the one that matters: one stale price makes the total stale.
        m.put("priceLastUpdated", oldestRate);
        m.put("ratesStale", oldestRate != null && oldestRate.isBefore(LocalDateTime.now().minusDays(STALE_RATE_DAYS)));
        m.put("staleRateDays", STALE_RATE_DAYS);
        return m;
    }

    private Map<String, Object> lineMap(LeadStandardBomItemEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("seqNo", e.getSeqNo());
        m.put("scopeActivity", e.getScopeActivity());
        m.put("category", e.getCategory());
        m.put("itemName", e.getItemName());
        m.put("bomItemId", e.getBomItemId());
        m.put("variantId", e.getVariantId());
        m.put("make", e.getMake());
        m.put("specification", e.getSpecification());
        m.put("unit", e.getUnit());
        m.put("quantity", e.getQuantity());
        m.put("unitRate", e.getUnitRate());
        m.put("rateUpdatedAt", e.getRateUpdatedAt());
        m.put("rateStale", e.getRateUpdatedAt() != null
                && e.getRateUpdatedAt().isBefore(LocalDateTime.now().minusDays(STALE_RATE_DAYS)));
        m.put("notes", e.getNotes());
        return m;
    }

    private Map<String, Object> scopeLineMap(LeadStandardBomScopeItemEntity s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("seqNo", s.getSeqNo());
        m.put("activity", s.getActivity());
        m.put("category", s.getCategory());
        m.put("specification", s.getSpecification());
        m.put("unit", s.getUnit());
        m.put("weightPct", s.getWeightPct());
        m.put("weightManual", Boolean.TRUE.equals(s.getWeightManual()));
        m.put("notes", s.getNotes());
        m.put("subItems", scopeSubItems.parse(s.getSubItems()));
        return m;
    }

    private String userName(Long userId) {
        if (userId == null) return null;
        return usersRepo.findById(userId).map(u -> u.getName()).orElse(null);
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────

    private static String plain(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString();
    }

    private static String kw(BigDecimal v) {
        return plain(v) + " kW";
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
