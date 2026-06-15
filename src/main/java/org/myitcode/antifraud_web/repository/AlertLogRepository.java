package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.AlertLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AlertLogRepository extends JpaRepository<AlertLogEntity, Long> {
}