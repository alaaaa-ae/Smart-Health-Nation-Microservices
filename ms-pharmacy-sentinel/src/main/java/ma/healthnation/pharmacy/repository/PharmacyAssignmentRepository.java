package ma.healthnation.pharmacy.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import ma.healthnation.pharmacy.entity.PharmacySector;

@Repository
public class PharmacyAssignmentRepository {
    private final JdbcTemplate jdbc;
    private final DataClassRowMapper<Assignment> mapper = new DataClassRowMapper<>(Assignment.class);

    public PharmacyAssignmentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Assignment(UUID id, String pharmacyCode, String pharmacistUid, String inpe,
                             OffsetDateTime startedAt, OffsetDateTime endedAt) {}

    public record Office(String code, String name, PharmacySector sector) {
        public Office(String code, String name) {
            this(code, name, PharmacySector.PRIVATE);
        }
    }

    public List<Assignment> list(String office) {
        return jdbc.query("""
                SELECT * FROM pharmacist_assignment
                WHERE pharmacy_code = ? ORDER BY started_at DESC, id
                """, mapper, office);
    }

    public Optional<Assignment> create(String office, String uid, String inpe) {
        return jdbc.query("""
                INSERT INTO pharmacist_assignment (id, pharmacy_code, pharmacist_uid, inpe)
                SELECT ?, code, ?, ? FROM pharmacy_office WHERE code = ? AND active
                ON CONFLICT (pharmacist_uid) WHERE ended_at IS NULL DO NOTHING
                RETURNING *
                """, mapper, UUID.randomUUID(), uid, inpe, office).stream().findFirst();
    }

    public Optional<Assignment> end(String office, UUID id) {
        return jdbc.query("""
                UPDATE pharmacist_assignment
                SET ended_at = COALESCE(ended_at, CURRENT_TIMESTAMP)
                WHERE pharmacy_code = ? AND id = ?
                RETURNING *
                """, mapper, office, id).stream().findFirst();
    }

    public List<Office> accessibleOffices(String uid, String inpe) {
        return jdbc.query("""
                SELECT o.code, o.name, o.sector FROM pharmacy_office o
                JOIN pharmacist_assignment a ON a.pharmacy_code = o.code
                WHERE a.pharmacist_uid = ? AND a.inpe = ? AND a.ended_at IS NULL AND o.active
                ORDER BY o.name, o.code
                """, new DataClassRowMapper<>(Office.class), uid, inpe);
    }

    public boolean hasAssignmentHistory(String uid) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM pharmacist_assignment WHERE pharmacist_uid = ?)
                """, Boolean.class, uid));
    }
}
