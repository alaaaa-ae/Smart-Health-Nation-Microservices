package com.g4.msaigrc.persistence.repository;

import com.g4.msaigrc.domain.AiSystemStatus;
import com.g4.msaigrc.persistence.entity.AiSystemEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.g4.msaigrc.domain.RiskClass;
import java.util.Collection;

import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

public interface AiSystemRepository extends JpaRepository<AiSystemEntity, UUID> {
    long countByStatus(AiSystemStatus status);
    Page<AiSystemEntity> findAllByOwnerUidOrderByDeclaredAtDesc(String ownerUid, Pageable pageable);
    Page<AiSystemEntity> findAllByStatusOrderByDeclaredAtAsc(AiSystemStatus status, Pageable pageable);
    Page<AiSystemEntity> findAllByStatusOrderByRegisteredAtDesc(AiSystemStatus status, Pageable pageable);
    Page<AiSystemEntity> findAllByStatusIn(java.util.Collection<AiSystemStatus> statuses, Pageable pageable);
    Page<AiSystemEntity> findAllByStatusAndAssignedAgentUid(AiSystemStatus status, String assignedAgentUid, Pageable pageable);
    Page<AiSystemEntity> findAllByStatus(AiSystemStatus status, Pageable pageable);
    java.util.List<AiSystemEntity> findAllByStatusAndIncompleteDeadlineLessThanEqual(AiSystemStatus status, Instant deadline);
    @Query("select ai from AiSystemEntity ai left join RiskClassificationEntity rc on rc.aiSystemId = ai.id " +
            "where ai.status = :status and (:q is null or lower(ai.name) like lower(concat('%', :q, '%')) " +
            "or lower(ai.organization) like lower(concat('%', :q, '%'))) " +
            "and (:riskClass is null or rc.validatedClass = :riskClass)")
    Page<AiSystemEntity> searchRegistry(@Param("status") AiSystemStatus status, @Param("q") String q,
                                        @Param("riskClass") RiskClass riskClass, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select ai from AiSystemEntity ai where ai.id = :id")
    Optional<AiSystemEntity> findByIdForUpdate(@Param("id") UUID id);
}
