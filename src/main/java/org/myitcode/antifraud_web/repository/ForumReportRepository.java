package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.ForumReportEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ForumReportRepository extends JpaRepository<ForumReportEntity, Long> {
    Page<ForumReportEntity> findByStatusOrderByCreateTimeAsc(String status, Pageable pageable);
}
