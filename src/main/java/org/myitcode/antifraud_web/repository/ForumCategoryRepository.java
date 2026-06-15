package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.ForumCategoryEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ForumCategoryRepository extends JpaRepository<ForumCategoryEntity, Long> {
    List<ForumCategoryEntity> findByEnabledTrueOrderBySortOrderAscIdAsc();
    List<ForumCategoryEntity> findAllByOrderBySortOrderAscIdAsc();
}
