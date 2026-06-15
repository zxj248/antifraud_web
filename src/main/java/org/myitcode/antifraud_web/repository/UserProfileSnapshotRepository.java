package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.UserProfileSnapshotEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserProfileSnapshotRepository extends JpaRepository<UserProfileSnapshotEntity, Long> {

    Optional<UserProfileSnapshotEntity> findByUserIdAndSnapshotMonth(String userId, String snapshotMonth);

    List<UserProfileSnapshotEntity> findByUserIdOrderBySnapshotMonthDesc(String userId);

    List<UserProfileSnapshotEntity> findTop2ByUserIdOrderBySnapshotMonthDesc(String userId);
}
