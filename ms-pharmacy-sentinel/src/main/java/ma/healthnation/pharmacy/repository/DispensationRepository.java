package ma.healthnation.pharmacy.repository;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import ma.healthnation.pharmacy.entity.DispensationTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface DispensationRepository extends JpaRepository<DispensationTransaction, UUID> {
    @Transactional
    @Modifying
    @Query(value = """
            insert into dispensation_transaction (id, actor_uid, office_code, request_hash, expected_lines)
            values (:id, :uid, :office, :hash, 1) on conflict (id) do nothing
            """, nativeQuery = true)
    void create(UUID id, String uid, String office, String hash);

    Optional<DispensationTransaction> findByIdAndActorUidAndOfficeCode(UUID id, String actorUid, String officeCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<DispensationTransaction> findForUpdateByIdAndActorUidAndOfficeCode(
            UUID id, String actorUid, String officeCode);
}
