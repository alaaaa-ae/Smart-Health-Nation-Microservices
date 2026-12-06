package ma.healthnation.pharmacy.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import ma.healthnation.pharmacy.entity.DispensationBillingLine;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface DispensationBillingRepository extends JpaRepository<DispensationBillingLine, DispensationBillingLine.Key> {
    @Modifying
    @Query(value = """
            insert into dispensation_billing_line (transaction_id, line_number, status)
            values (:id, 1, 'HORS_AMO') on conflict (transaction_id, line_number) do nothing
            """, nativeQuery = true)
    void markOutsideAmo(UUID id);

    @Query("select line.status from DispensationBillingLine line where line.id.transactionId = :id")
    List<String> billingStatuses(UUID id);

    @Query("select line.status from DispensationBillingLine line where line.id = :key")
    Optional<String> billingStatus(DispensationBillingLine.Key key);

    @Modifying
    @Query(value = """
            insert into dispensation_billing_line (transaction_id, line_number, status)
            values (:id, :lineNumber, :status) on conflict (transaction_id, line_number)
            do update set status = excluded.status
            """, nativeQuery = true)
    void saveBillingStatus(UUID id, int lineNumber, String status);
}
