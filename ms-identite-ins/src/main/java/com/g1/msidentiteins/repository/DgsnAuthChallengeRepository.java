package com.g1.msidentiteins.repository;

import com.g1.msidentiteins.entity.DgsnAuthChallenge;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface DgsnAuthChallengeRepository extends JpaRepository<DgsnAuthChallenge, String> {

    /** Locks the row so two consents cannot both consume the same signature. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from DgsnAuthChallenge c where c.id = :id")
    Optional<DgsnAuthChallenge> findForUpdate(@Param("id") String id);
}
