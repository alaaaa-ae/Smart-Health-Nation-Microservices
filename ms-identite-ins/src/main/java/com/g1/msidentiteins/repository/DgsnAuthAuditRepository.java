package com.g1.msidentiteins.repository;

import com.g1.msidentiteins.entity.DgsnAuthAudit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DgsnAuthAuditRepository extends JpaRepository<DgsnAuthAudit, Long> {

    List<DgsnAuthAudit> findTop20ByCnieOrderByCreatedAtDesc(String cnie);
}
