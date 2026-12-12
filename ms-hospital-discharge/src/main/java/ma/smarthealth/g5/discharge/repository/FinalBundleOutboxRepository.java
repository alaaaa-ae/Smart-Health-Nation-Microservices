package ma.smarthealth.g5.discharge.repository;

import jakarta.persistence.LockModeType;
import java.util.List;
import ma.smarthealth.g5.discharge.domain.FinalBundleOutbox;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface FinalBundleOutboxRepository extends JpaRepository<FinalBundleOutbox, Long> {
    boolean existsByDischargeId(Long dischargeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from FinalBundleOutbox o where o.publishedAt is null order by o.createdAt, o.id")
    List<FinalBundleOutbox> lockPending(Pageable pageable);

    @Query("select o from FinalBundleOutbox o, DischargeWorkflow w where w.id = o.dischargeId "
            + "and o.publishedAt is not null and w.status in "
            + "(ma.smarthealth.g5.discharge.domain.DischargeStatus.WAITING_PUBLICATION, "
            + "ma.smarthealth.g5.discharge.domain.DischargeStatus.WAITING_G4_SYNC) order by o.publishedAt asc")
    List<FinalBundleOutbox> findAcknowledgedWithPendingWorkflow(Pageable pageable);
}
