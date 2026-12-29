package com.istlgroup.istl_group_crm_backend.repo;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.istlgroup.istl_group_crm_backend.entity.LeadStandardBomEntity;

public interface LeadStandardBomRepo extends JpaRepository<LeadStandardBomEntity, Long> {

    List<LeadStandardBomEntity> findByTemplateIdAndDeletedAtIsNullOrderByCapacityKwAsc(Long templateId);

    Optional<LeadStandardBomEntity> findByIdAndDeletedAtIsNull(Long id);

    /** The live standard for an exact capacity — DECIMAL equality, so 5 matches 5.000. */
    Optional<LeadStandardBomEntity> findFirstByTemplateIdAndCapacityKwAndDeletedAtIsNull(Long templateId, BigDecimal capacityKw);
}
