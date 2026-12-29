package com.istlgroup.istl_group_crm_backend.repo;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.istlgroup.istl_group_crm_backend.entity.AuthorizedSignatoryEntity;

@Repository
public interface AuthorizedSignatoryRepository extends JpaRepository<AuthorizedSignatoryEntity, Long> {

    /** Master-list search. Every filter is optional (pass null to skip). */
    @Query("""
        SELECT s FROM AuthorizedSignatoryEntity s
        WHERE (:active IS NULL OR s.active = :active)
          AND (:q IS NULL
               OR LOWER(s.fullName)    LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(s.designation) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(s.email)       LIKE LOWER(CONCAT('%', :q, '%'))
               OR s.mobile             LIKE CONCAT('%', :q, '%'))
        ORDER BY s.fullName
    """)
    List<AuthorizedSignatoryEntity> search(@Param("q") String q, @Param("active") Boolean active);

    /** Every active signatory — available for POs of any Group / Sub-Group. */
    @Query("SELECT s FROM AuthorizedSignatoryEntity s WHERE s.active = true ORDER BY s.fullName")
    List<AuthorizedSignatoryEntity> findAllActive();

    Optional<AuthorizedSignatoryEntity> findByUserId(Long userId);

    List<AuthorizedSignatoryEntity> findByUserIdIsNotNull();
}
