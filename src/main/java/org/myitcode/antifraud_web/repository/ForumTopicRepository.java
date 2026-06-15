package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.ForumTopicEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ForumTopicRepository extends JpaRepository<ForumTopicEntity, Long> {

    @Query("""
            select t from ForumTopicEntity t
            where t.status = 'PUBLISHED'
              and (:categoryId is null or t.categoryId = :categoryId)
            order by t.pinned desc, t.updateTime desc, t.id desc
            """)
    Page<ForumTopicEntity> findPublished(@Param("categoryId") Long categoryId, Pageable pageable);

    Page<ForumTopicEntity> findByStatusOrderByCreateTimeAsc(String status, Pageable pageable);

    @Modifying
    @Query("update ForumTopicEntity t set t.viewCount = coalesce(t.viewCount, 0) + 1 where t.id = :id")
    int incrementViewCount(@Param("id") Long id);

    @Modifying
    @Query("update ForumTopicEntity t set t.replyCount = coalesce(t.replyCount, 0) + :delta where t.id = :id")
    int adjustReplyCount(@Param("id") Long id, @Param("delta") long delta);
}
