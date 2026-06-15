package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.RiskStrategyEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface RiskStrategyConfigRepository extends JpaRepository<RiskStrategyEntity, Long> {
    Optional<RiskStrategyEntity> findByUserType(String userType);

    boolean existsByUserType(String userType);
}