package ma.healthnation.pharmacy.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import ma.healthnation.pharmacy.entity.ShortageAvailability;
import ma.healthnation.pharmacy.entity.ShortageReportEntity;
import ma.healthnation.pharmacy.entity.ShortageStatus;
import ma.healthnation.pharmacy.entity.ShortageSource;
import ma.healthnation.pharmacy.entity.PharmacySector;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class ShortageReportRepository {
    private static final RowMapper<ShortageReportEntity> ROW_MAPPER = ShortageReportRepository::mapRow;

    private final JdbcTemplate jdbc;

    public ShortageReportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(ShortageReportEntity report) {
        jdbc.update("""
                insert into shortage_report
                    (id, pharmacy_code, medication_system, medication_code, availability, status,
                     source, reporter_uid, reported_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, report.id(), report.pharmacyCode(), report.medicationSystem(), report.medicationCode(),
                report.availability().name(), report.status().name(), report.source().name(), report.reporterUid(),
                OffsetDateTime.ofInstant(report.reportedAt(), ZoneOffset.UTC));
    }

    public void appendEvent(UUID reportId, String eventType, String actorUid, Instant occurredAt) {
        jdbc.update("""
                insert into shortage_report_event (report_id, event_type, actor_uid, occurred_at)
                values (?, ?, ?, ?)
                """, reportId, eventType, actorUid, OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC));
    }

    public Optional<ShortageReportEntity> findByIdAndPharmacy(UUID id, String pharmacyCode) {
        return jdbc.query("""
                select id, pharmacy_code, medication_system, medication_code, availability, status, source,
                       reporter_uid, reported_at, resolved_by_uid, resolved_at
                from shortage_report where id = ? and pharmacy_code = ?
                """, ROW_MAPPER, id, pharmacyCode).stream().findFirst();
    }

    public List<ShortageReportEntity> findByPharmacy(String pharmacyCode, ShortageStatus status, int limit) {
        StringBuilder sql = new StringBuilder("""
                select id, pharmacy_code, medication_system, medication_code, availability, status, source,
                       reporter_uid, reported_at, resolved_by_uid, resolved_at
                from shortage_report where pharmacy_code = ?
                """);
        List<Object> arguments = new ArrayList<>();
        arguments.add(pharmacyCode);
        if (status != null) {
            sql.append(" and status = ?");
            arguments.add(status.name());
        }
        sql.append(" order by reported_at desc, id desc limit ?");
        arguments.add(limit);
        return jdbc.query(sql.toString(), ROW_MAPPER, arguments.toArray());
    }

    public List<ActiveShortage> findActiveForConsolidation(String medicationSystem, String medicationCode,
                                                           PharmacySector sector) {
        StringBuilder sql = new StringBuilder("""
                select report.pharmacy_code, report.medication_system, report.medication_code, report.availability
                from shortage_report report
                join pharmacy_office office on office.code = report.pharmacy_code
                where report.status = 'REPORTED' and office.sector = ?
                """);
        List<Object> arguments = new ArrayList<>();
        arguments.add(sector.name());
        if (medicationSystem != null) {
            sql.append(" and report.medication_system = ? and report.medication_code = ?");
            arguments.add(medicationSystem);
            arguments.add(medicationCode);
        }
        sql.append(" order by report.medication_system, report.medication_code, report.pharmacy_code");
        return jdbc.query(sql.toString(), (rs, rowNumber) -> new ActiveShortage(
                rs.getString("pharmacy_code"),
                rs.getString("medication_system"),
                rs.getString("medication_code"),
                ShortageAvailability.valueOf(rs.getString("availability"))), arguments.toArray());
    }

    public boolean resolve(UUID id, String pharmacyCode, String actorUid, Instant resolvedAt) {
        return jdbc.update("""
                update shortage_report
                set status = 'RESOLVED', resolved_by_uid = ?, resolved_at = ?
                where id = ? and pharmacy_code = ? and status = 'REPORTED'
                """, actorUid, OffsetDateTime.ofInstant(resolvedAt, ZoneOffset.UTC), id, pharmacyCode) == 1;
    }

    public Optional<ShortageReportEntity> findActiveForInventory(
            String pharmacyCode, String medicationSystem, String medicationCode) {
        return jdbc.query("""
                select id, pharmacy_code, medication_system, medication_code, availability, status, source,
                       reporter_uid, reported_at, resolved_by_uid, resolved_at
                from shortage_report
                where pharmacy_code = ? and medication_system = ? and medication_code = ? and status = 'REPORTED'
                for update
                """, ROW_MAPPER, pharmacyCode, medicationSystem, medicationCode).stream().findFirst();
    }

    public void updateAutomaticAvailability(UUID id, ShortageAvailability availability) {
        jdbc.update("""
                update shortage_report set availability = ?
                where id = ? and source = 'AUTOMATIC' and status = 'REPORTED'
                """, availability.name(), id);
    }

    public boolean resolveAutomatic(UUID id, String actorUid, Instant resolvedAt) {
        return jdbc.update("""
                update shortage_report
                set status = 'RESOLVED', resolved_by_uid = ?, resolved_at = ?
                where id = ? and source = 'AUTOMATIC' and status = 'REPORTED'
                """, actorUid, OffsetDateTime.ofInstant(resolvedAt, ZoneOffset.UTC), id) == 1;
    }

    private static ShortageReportEntity mapRow(ResultSet rs, int rowNumber) throws SQLException {
        OffsetDateTime reportedAt = rs.getObject("reported_at", OffsetDateTime.class);
        OffsetDateTime resolvedAt = rs.getObject("resolved_at", OffsetDateTime.class);
        return new ShortageReportEntity(
                rs.getObject("id", UUID.class),
                rs.getString("pharmacy_code"),
                rs.getString("medication_system"),
                rs.getString("medication_code"),
                ShortageAvailability.valueOf(rs.getString("availability")),
                ShortageStatus.valueOf(rs.getString("status")),
                ShortageSource.valueOf(rs.getString("source")),
                rs.getString("reporter_uid"),
                reportedAt.toInstant(),
                rs.getString("resolved_by_uid"),
                resolvedAt == null ? null : resolvedAt.toInstant());
    }

    public record ActiveShortage(
            String pharmacyCode,
            String medicationSystem,
            String medicationCode,
            ShortageAvailability availability) {
    }
}
