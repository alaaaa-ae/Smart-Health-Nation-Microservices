package ma.healthnation.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "dispensation_transaction")
public class DispensationTransaction {
    @Id
    private UUID id;

    @Column(name = "actor_uid", nullable = false, length = 64)
    private String actorUid;

    @Column(name = "office_code", nullable = false, length = 64)
    private String officeCode;

    @Column(name = "confirmed_at", nullable = false)
    private Instant confirmedAt;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_hash", nullable = false, length = 64)
    private String hash;

    @Column(name = "dpi_status", nullable = false, length = 32)
    private String dpi;

    @Column(name = "expected_lines", nullable = false)
    private int expectedLines;

    protected DispensationTransaction() {}

    public String hash() { return hash; }
    public Instant confirmedAt() { return confirmedAt; }
    public String dpi() { return dpi; }
    public int expectedLines() { return expectedLines; }

    public void updateDpiStatus(String status) {
        this.dpi = status;
    }
}
