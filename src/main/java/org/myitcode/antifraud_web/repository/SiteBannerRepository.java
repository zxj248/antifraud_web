package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.SiteBannerEntity;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface SiteBannerRepository extends JpaRepository<SiteBannerEntity, Long> {

    @Query("""
            select b from SiteBannerEntity b
            where b.enabled = true
              and (:position is null or b.position = :position)
              and (b.startTime is null or b.startTime <= :now)
              and (b.endTime is null or b.endTime >= :now)
            order by b.sortOrder asc, b.id desc
            """)
    List<SiteBannerEntity> findActive(@Param("position") String position, @Param("now") LocalDateTime now);

    List<SiteBannerEntity> findByPositionOrderBySortOrderAscIdDesc(String position);

    List<SiteBannerEntity> findAllByOrderBySortOrderAscIdDesc();
}
