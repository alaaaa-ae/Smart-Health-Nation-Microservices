package ma.smarthealth.g5.discharge.repository;
import ma.smarthealth.g5.discharge.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Pageable;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
public interface DischargeWorkflowRepository extends JpaRepository<DischargeWorkflow, Long> {
 @Query("select w.status as status, count(w) as total from DischargeWorkflow w group by w.status")
 List<WorkflowStatusCount> countGroupedByStatus();
 @Query("select w.hospitalId as hospitalId, count(w) as total from DischargeWorkflow w group by w.hospitalId order by w.hospitalId")
 List<HospitalWorkflowCount> countGroupedByHospital();
 long countByFinalBundleJsonIsNotNullAndStatus(DischargeStatus status);
 long countByFinalBundleJsonIsNotNullAndStatusIn(java.util.Collection<DischargeStatus> statuses);
 interface WorkflowStatusCount { DischargeStatus getStatus(); long getTotal(); }
 interface HospitalWorkflowCount { String getHospitalId(); long getTotal(); }
 @Lock(LockModeType.PESSIMISTIC_WRITE)
 @Query("select w from DischargeWorkflow w where w.id = :id")
 Optional<DischargeWorkflow> findLockedById(@Param("id") Long id);
 Optional<DischargeWorkflow> findByEncounterId(String encounterId);
 Page<DischargeWorkflow> findByFinalBundleJsonIsNotNullOrderByIdAsc(Pageable pageable);
 boolean existsByEncounterId(String encounterId);
 Page<DischargeWorkflow> findByPatientIns(String patientIns, Pageable pageable);
 Page<DischargeWorkflow> findByDoctorInpe(String doctorInpe, Pageable pageable);
 Page<DischargeWorkflow> findByHospitalIdAndStatus(String hospitalId, DischargeStatus status, Pageable pageable);
 Page<DischargeWorkflow> findByDoctorInpeAndHospitalId(String doctorInpe, String hospitalId, Pageable pageable);
 Page<DischargeWorkflow> findByDoctorInpeAndHospitalIdAndStatus(String doctorInpe, String hospitalId, DischargeStatus status, Pageable pageable);
 List<DischargeWorkflow> findByHospitalIdAndStatusOrderByUpdatedAtDesc(String hospitalId, DischargeStatus status);
 List<DischargeWorkflow> findByHospitalIdOrderByUpdatedAtDesc(String hospitalId);
 List<DischargeWorkflow> findByPatientInsOrderByUpdatedAtDesc(String patientIns);
}

