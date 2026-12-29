package com.istlgroup.istl_group_crm_backend.repo;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.istlgroup.istl_group_crm_backend.entity.TenderPerformanceSecurityEntity;

public interface TenderPerformanceSecurityRepo extends JpaRepository<TenderPerformanceSecurityEntity, Long> {

    List<TenderPerformanceSecurityEntity> findByTenderIdAndDeletedAtIsNullOrderByIssueDateAscIdAsc(Long tenderId);

    Optional<TenderPerformanceSecurityEntity> findByIdAndDeletedAtIsNull(Long id);

    // file_data is not mapped on the entity (see its javadoc) — these two are the only way in and out.

    @Query(value = "SELECT file_data FROM tender_performance_securities WHERE id = :id AND deleted_at IS NULL",
           nativeQuery = true)
    byte[] findFileDataById(@Param("id") Long id);

    @Modifying
    @Query(value = "UPDATE tender_performance_securities SET file_data = :data, file_name = :name, "
                 + "file_type = :type, file_size = :size, updated_at = NOW() WHERE id = :id",
           nativeQuery = true)
    int storeFile(@Param("id") Long id, @Param("data") byte[] data, @Param("name") String name,
                  @Param("type") String type, @Param("size") Long size);
}
