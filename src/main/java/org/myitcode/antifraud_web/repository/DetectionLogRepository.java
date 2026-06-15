package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.DetectionLogEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 欺诈检测日志数据访问层
 * 对应数据库表：fraud_detection_log
 */
@Repository
public interface DetectionLogRepository extends JpaRepository<DetectionLogEntity, Long> {

    /**
     * 根据会话ID查找日志
     * 用于检查某次会话是否已经存在或获取历史记录
     */
    Optional<DetectionLogEntity> findBySessionId(String sessionId);

    /**
     * 统计某个用户的检测记录数量
     */
    long countByUserId(String userId);

        // 【新增】查找最近 1 秒内是否存在相同的记录
        // 注意：需要根据你的实体类字段调整


    boolean existsByUserIdAndInputContentAndCreateTimeAfter(
            String userId,
            String inputContent,
            LocalDateTime time // 改为 LocalDateTime
    );

    Page<DetectionLogEntity> findByUserIdOrderByCreateTimeDesc(String userId, Pageable pageable);

    java.util.List<DetectionLogEntity> findByUserIdAndCreateTimeBetweenOrderByCreateTimeDesc(
            String userId,
            LocalDateTime startInclusive,
            LocalDateTime endExclusive,
            Pageable pageable);
}