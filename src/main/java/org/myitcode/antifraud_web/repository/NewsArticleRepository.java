package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.NewsArticleEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface NewsArticleRepository extends JpaRepository<NewsArticleEntity, Long> {

    @Query("""
            select n from NewsArticleEntity n
            where n.status = 'PUBLISHED'
              and (:category is null or :category = '' or n.category = :category)
            order by n.pinned desc, n.publishTime desc, n.id desc
            """)
    Page<NewsArticleEntity> findPublished(@Param("category") String category, Pageable pageable);

    Page<NewsArticleEntity> findByStatusOrderByPublishTimeDescIdDesc(String status, Pageable pageable);

    Page<NewsArticleEntity> findAllByOrderByCreateTimeDesc(Pageable pageable);

    @Modifying
    @Query("update NewsArticleEntity n set n.viewCount = coalesce(n.viewCount, 0) + 1 where n.id = :id")
    int incrementViewCount(@Param("id") Long id);
}
