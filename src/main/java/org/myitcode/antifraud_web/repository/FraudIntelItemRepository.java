package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.FraudIntelItemEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface FraudIntelItemRepository extends JpaRepository<FraudIntelItemEntity, Long> {

    Optional<FraudIntelItemEntity> findByDedupHash(String dedupHash);

    Page<FraudIntelItemEntity> findByReviewStatusOrderByImpactScoreDescFetchedAtDesc(String reviewStatus, Pageable pageable);

    Page<FraudIntelItemEntity> findAllByOrderByFetchedAtDesc(Pageable pageable);
}
