package ma.healthnation.pharmacy.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ma.healthnation.pharmacy.dto.SalesBatchResponse;
import ma.healthnation.pharmacy.entity.SalesBatchStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class SalesRepository {
    private static final String BATCH_COLUMNS = """
            id, pharmacy_code, sales_date, source, record_count, total_quantity, status,
            rejection_reason, submitted_by_uid, received_at
            """;
    private static final RowMapper<SalesBatchResponse> BATCH_MAPPER = SalesRepository::mapBatch;

    private final JdbcTemplate jdbc;

    public SalesRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<StoredBatch> findAccepted(String pharmacyCode, LocalDate salesDate) {
        return jdbc.query("select " + BATCH_COLUMNS + ", payload_checksum from sales_ingestion_batch"
                        + " where pharmacy_code = ? and sales_date = ? and status = 'ACCEPTED'",
                (rs, row) -> new StoredBatch(mapBatch(rs, row), rs.getString("payload_checksum")),
                pharmacyCode, salesDate).stream().findFirst();
    }

    public boolean insertBatch(SalesBatchResponse batch, String checksum) {
        return jdbc.update("""
                insert into sales_ingestion_batch
                    (id, pharmacy_code, sales_date, source, payload_checksum, record_count, total_quantity,
                     status, submitted_by_uid, received_at, rejection_reason)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (pharmacy_code, sales_date) where status = 'ACCEPTED' do nothing
                """, batch.id(), batch.pharmacyCode(), batch.salesDate(), batch.source(), checksum,
                batch.recordCount(), batch.totalQuantity(), batch.status().name(), batch.submittedByUid(),
                OffsetDateTime.ofInstant(batch.receivedAt(), ZoneOffset.UTC), batch.rejectionReason()) == 1;
    }

    public void insertLines(UUID batchId, List<Line> lines) {
        jdbc.batchUpdate("insert into sales_line (batch_id, medication_id, quantity) values (?, ?, ?)",
                lines, lines.size(), (statement, line) -> {
                    statement.setObject(1, batchId);
                    statement.setObject(2, line.medicationId());
                    statement.setLong(3, line.quantity());
                });
    }

    public List<SalesBatchResponse> findByPharmacy(String pharmacyCode, int limit) {
        return jdbc.query("select " + BATCH_COLUMNS + " from sales_ingestion_batch where pharmacy_code = ?"
                + " order by received_at desc, id desc limit ?", BATCH_MAPPER, pharmacyCode, limit);
    }

    public List<SalesBatchResponse> findBySalesDate(LocalDate salesDate) {
        return jdbc.query("select " + BATCH_COLUMNS + " from sales_ingestion_batch where sales_date = ?"
                + " order by pharmacy_code, received_at desc", BATCH_MAPPER, salesDate);
    }

    public List<LineView> findLines(UUID batchId, String pharmacyCode) {
        return jdbc.query("""
                select m.system, m.code, m.international_nonproprietary_name, m.brand_name, l.quantity
                from sales_line l
                join sales_ingestion_batch b on b.id = l.batch_id
                join medication_catalog m on m.id = l.medication_id
                where l.batch_id = ? and b.pharmacy_code = ?
                order by m.international_nonproprietary_name, m.code
                """, (rs, row) -> new LineView(rs.getString("system"), rs.getString("code"),
                rs.getString("international_nonproprietary_name"), rs.getString("brand_name"),
                rs.getLong("quantity")), batchId, pharmacyCode);
    }

    private static SalesBatchResponse mapBatch(ResultSet rs, int row) throws SQLException {
        Instant receivedAt = rs.getObject("received_at", OffsetDateTime.class).toInstant();
        return new SalesBatchResponse(
                rs.getObject("id", UUID.class),
                rs.getString("pharmacy_code"),
                rs.getObject("sales_date", LocalDate.class),
                rs.getString("source"),
                rs.getInt("record_count"),
                rs.getLong("total_quantity"),
                SalesBatchStatus.valueOf(rs.getString("status")),
                rs.getString("rejection_reason"),
                rs.getString("submitted_by_uid"),
                receivedAt);
    }

    public record StoredBatch(SalesBatchResponse batch, String checksum) {}

    public record Line(UUID medicationId, long quantity) {}

    public record LineView(String system, String code, String internationalNonproprietaryName,
                           String brandName, long quantity) {}
}
