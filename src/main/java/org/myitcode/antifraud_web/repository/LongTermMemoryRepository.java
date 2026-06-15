package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.LongTermMemoryEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface LongTermMemoryRepository extends JpaRepository<LongTermMemoryEntity, Long> {

    Page<LongTermMemoryEntity> findByUserIdOrderByEventTimestampDesc(String userId, Pageable pageable);

    Page<LongTermMemoryEntity> findTop50ByDeviceIdOrderByEventTimestampDesc(String deviceId, Pageable pageable);

    long countByUserId(String userId);

    List<LongTermMemoryEntity> findByUserIdAndEventTimestampAfterOrderByEventTimestampDesc(
            String userId, LocalDateTime after, Pageable pageable);

    List<LongTermMemoryEntity> findByUserIdAndImpactScoreGreaterThanEqualOrderByImpactScoreDescEventTimestampDesc(
            String userId, Double minImpact, Pageable pageable);

    List<LongTermMemoryEntity> findByUserIdAndEventTimestampBetweenOrderByEventTimestampDesc(
            String userId, LocalDateTime startInclusive, LocalDateTime endExclusive, Pageable pageable);

    List<LongTermMemoryEntity> findByUserIdAndEventTimestampBeforeOrderByEventTimestampDesc(
            String userId, LocalDateTime before, Pageable pageable);

    @Query("SELECT DISTINCT m.userId FROM LongTermMemoryEntity m WHERE m.userId IS NOT NULL AND m.userId <> ''")
    List<String> findDistinctUserIds();
}
