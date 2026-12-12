package ma.healthnation.pharmacy.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Enrolment of offices in the sentinel network (table sentinel_enrollment). */
@Repository
public class SentinelNetworkRepository {
    private final JdbcTemplate jdbc;

    public SentinelNetworkRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Member> findActive() {
        return jdbc.query("""
                select e.pharmacy_code, o.name, o.region_code, o.province_code, o.active, e.enrolled_at
                from sentinel_enrollment e
                join pharmacy_office o on o.code = e.pharmacy_code
                where e.ended_at is null
                order by o.region_code, o.name, e.pharmacy_code
                """, (rs, row) -> new Member(rs.getString("pharmacy_code"), rs.getString("name"),
                rs.getString("region_code"), rs.getString("province_code"), rs.getBoolean("active"),
                rs.getObject("enrolled_at", OffsetDateTime.class).toInstant()));
    }

    public Optional<Instant> activeSince(String pharmacyCode) {
        return jdbc.query("select enrolled_at from sentinel_enrollment where pharmacy_code = ? and ended_at is null",
                (rs, row) -> rs.getObject("enrolled_at", OffsetDateTime.class).toInstant(), pharmacyCode)
                .stream().findFirst();
    }

    public void enroll(String pharmacyCode, String actorUid, Instant at) {
        jdbc.update("""
                insert into sentinel_enrollment (id, pharmacy_code, enrolled_at, enrolled_by)
                values (?, ?, ?, ?)
                """, UUID.randomUUID(), pharmacyCode, OffsetDateTime.ofInstant(at, ZoneOffset.UTC), actorUid);
    }

    public boolean end(String pharmacyCode, String actorUid, Instant at) {
        return jdbc.update("""
                update sentinel_enrollment set ended_at = ?, ended_by = ?
                where pharmacy_code = ? and ended_at is null
                """, OffsetDateTime.ofInstant(at, ZoneOffset.UTC), actorUid, pharmacyCode) == 1;
    }

    public record Member(String pharmacyCode, String name, String regionCode, String provinceCode,
                         boolean officeActive, Instant enrolledAt) {}
}
