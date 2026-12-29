package com.istlgroup.istl_group_crm_backend.repo;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.istlgroup.istl_group_crm_backend.entity.LeadStandardBomItemEntity;

public interface LeadStandardBomItemRepo extends JpaRepository<LeadStandardBomItemEntity, Long> {

    List<LeadStandardBomItemEntity> findByStandardBomIdOrderBySeqNoAscIdAsc(Long standardBomId);
}
