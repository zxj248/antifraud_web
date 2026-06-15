package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.ForumReplyEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ForumReplyRepository extends JpaRepository<ForumReplyEntity, Long> {
    List<ForumReplyEntity> findByTopicIdAndStatusOrderByCreateTimeAsc(Long topicId, String status);
    Page<ForumReplyEntity> findByStatusOrderByCreateTimeAsc(String status, Pageable pageable);
}
