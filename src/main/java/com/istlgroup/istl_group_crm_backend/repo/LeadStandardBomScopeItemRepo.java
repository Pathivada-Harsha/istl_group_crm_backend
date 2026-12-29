package com.istlgroup.istl_group_crm_backend.repo;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.istlgroup.istl_group_crm_backend.entity.LeadStandardBomScopeItemEntity;

public interface LeadStandardBomScopeItemRepo extends JpaRepository<LeadStandardBomScopeItemEntity, Long> {

    List<LeadStandardBomScopeItemEntity> findByStandardBomIdOrderBySeqNoAscIdAsc(Long standardBomId);
}
