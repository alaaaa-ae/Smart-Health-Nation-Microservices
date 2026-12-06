package ma.healthnation.pharmacy.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import ma.healthnation.pharmacy.entity.AdverseEventOutcome;
import ma.healthnation.pharmacy.entity.AdverseEventSeverity;
import ma.healthnation.pharmacy.entity.PharmacovigilanceReportEntity;
import ma.healthnation.pharmacy.entity.PharmacovigilanceReportStatus;
import ma.healthnation.pharmacy.entity.PharmacovigilanceAuthority;
import ma.healthnation.pharmacy.entity.PharmacovigilanceSubmissionStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class PharmacovigilanceReportRepository {
    private static final RowMapper<PharmacovigilanceReportEntity> ROW_MAPPER =
            PharmacovigilanceReportRepository::mapRow;

    private final JdbcTemplate jdbc;

    public PharmacovigilanceReportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(PharmacovigilanceReportEntity report) {
        jdbc.update("""
                insert into pharmacovigilance_report
                    (id, pharmacy_code, reporter_uid, medication_system, medication_code,
                     suspected_product_name, dosage_and_route, treatment_started_on, treatment_ended_on,
                     reaction_onset_date, reaction_description, reporter_assessed_severity,
                     reporter_reported_outcome, corrective_action, status, reported_at, destination,
                     submission_status, authority_reference, submitted_at, submission_message)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, report.id(), report.pharmacyCode(), report.reporterUid(), report.medicationSystem(),
                report.medicationCode(), report.suspectedProductName(), report.dosageAndRoute(),
                report.treatmentStartedOn(), report.treatmentEndedOn(), report.reactionOnsetDate(),
                report.reactionDescription(), report.reporterAssessedSeverity().name(),
                report.reporterReportedOutcome().name(), report.correctiveAction(), report.status().name(),
                OffsetDateTime.ofInstant(report.reportedAt(), ZoneOffset.UTC), report.destination().name(),
                report.submissionStatus().name(), report.authorityReference(),
                report.submittedAt() == null ? null : OffsetDateTime.ofInstant(report.submittedAt(), ZoneOffset.UTC),
                report.submissionMessage());
    }

    public void updateSubmission(UUID id, PharmacovigilanceSubmissionStatus status, String reference,
            OffsetDateTime submittedAt, String message) {
        jdbc.update("""
                update pharmacovigilance_report
                set submission_status = ?, authority_reference = ?, submitted_at = ?, submission_message = ?
                where id = ?
                """, status.name(), reference, submittedAt, message, id);
    }

    public Optional<PharmacovigilanceReportEntity> findByIdAndReporter(UUID id, String reporterUid) {
        return jdbc.query("""
                select * from pharmacovigilance_report where id = ? and reporter_uid = ?
                """, ROW_MAPPER, id, reporterUid).stream().findFirst();
    }

    public List<PharmacovigilanceReportEntity> findByReporter(String reporterUid, int limit) {
        return jdbc.query("""
                select * from pharmacovigilance_report
                where reporter_uid = ?
                order by reported_at desc, id desc
                limit ?
                """, ROW_MAPPER, reporterUid, limit);
    }

    private static PharmacovigilanceReportEntity mapRow(ResultSet rs, int rowNumber) throws SQLException {
        return new PharmacovigilanceReportEntity(
                rs.getObject("id", UUID.class),
                rs.getString("pharmacy_code"),
                rs.getString("reporter_uid"),
                rs.getString("medication_system"),
                rs.getString("medication_code"),
                rs.getString("suspected_product_name"),
                rs.getString("dosage_and_route"),
                localDate(rs, "treatment_started_on"),
                localDate(rs, "treatment_ended_on"),
                rs.getObject("reaction_onset_date", LocalDate.class),
                rs.getString("reaction_description"),
                AdverseEventSeverity.valueOf(rs.getString("reporter_assessed_severity")),
                AdverseEventOutcome.valueOf(rs.getString("reporter_reported_outcome")),
                rs.getString("corrective_action"),
                PharmacovigilanceReportStatus.valueOf(rs.getString("status")),
                rs.getObject("reported_at", OffsetDateTime.class).toInstant(),
                rs.getString("destination") == null ? null
                        : PharmacovigilanceAuthority.valueOf(rs.getString("destination")),
                PharmacovigilanceSubmissionStatus.valueOf(rs.getString("submission_status")),
                rs.getString("authority_reference"),
                rs.getObject("submitted_at", OffsetDateTime.class) == null ? null
                        : rs.getObject("submitted_at", OffsetDateTime.class).toInstant(),
                rs.getString("submission_message"));
    }

    private static LocalDate localDate(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }
}
