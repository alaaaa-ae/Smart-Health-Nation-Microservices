package ma.smarthealth.g5.discharge.repository;
import ma.smarthealth.g5.discharge.domain.DischargeEvent;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.List;
import java.util.Collection;
public interface DischargeEventRepository extends JpaRepository<DischargeEvent, Long> {
 Page<DischargeEvent> findAllByDischarge_IdOrderByCreatedAtDescIdDesc(Long dischargeId, Pageable pageable);
 Page<DischargeEvent> findAllByDischarge_IdAndEventTypeOrderByCreatedAtDescIdDesc(Long dischargeId, String eventType, Pageable pageable);
 List<DischargeEvent> findByDischargeIdOrderByCreatedAtDesc(Long dischargeId);
 Page<DischargeEvent> findAllByEventTypeAndDischarge_StatusInAndDischarge_FinalBundleJsonIsNullOrderByCreatedAtAscIdAsc(
         String eventType, Collection<DischargeStatus> statuses, Pageable pageable);
}

