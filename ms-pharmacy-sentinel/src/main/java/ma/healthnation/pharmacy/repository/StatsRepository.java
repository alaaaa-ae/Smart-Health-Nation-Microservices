package ma.healthnation.pharmacy.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read-only aggregates behind GET /api/v1/sentinel/stats. One query per indicator. */
@Repository
public class StatsRepository {
    /** Month buckets follow Moroccan civil time, like the sales dates. */
    private static final String ZONE = "Africa/Casablanca";

    private final JdbcTemplate jdbc;

    private final SanitarySignalRepository signals;

    public StatsRepository(JdbcTemplate jdbc, SanitarySignalRepository signals) {
        this.jdbc = jdbc;
        this.signals = signals;
    }

    public long countOffices() {
        return count("select count(*) from pharmacy_office");
    }

    public long countSentinels() {
        return count("""
                select count(*) from sentinel_enrollment e
                join pharmacy_office o on o.code = e.pharmacy_code
                where e.ended_at is null and o.active
                """);
    }

    public Participation participation(LocalDate day) {
        long expected = 0;
        long reporting = 0;
        for (var region : signals.participationByRegion(day)) {
            expected += region.expected();
            reporting += region.reporting();
        }
        return new Participation(expected, reporting);
    }

    public record Participation(long expected, long reporting) {}

    public long countActivePharmacists() {
        return count("select count(distinct pharmacist_uid) from pharmacist_assignment where ended_at is null");
    }

    public long countActiveMedications() {
        return count("select count(*) from medication_catalog where active");
    }

    public Map<String, Long> officesByRegion() {
        return grouped("select region_code, count(*) from pharmacy_office group by region_code");
    }

    /** [positive stock, known and fresh stock] over office/medication pairs updated since {@code freshSince}. */
    public long[] inventoryAvailability(Instant freshSince) {
        return jdbc.queryForObject("""
                select count(*) filter (where quantity > 0), count(*)
                from pharmacy_inventory where updated_at >= ?
                """, (rs, row) -> new long[] {rs.getLong(1), rs.getLong(2)}, utc(freshSince));
    }

    public Map<String, Long> shortagesByRegion(Instant since) {
        return grouped("""
                select o.region_code, count(*) from shortage_report s
                join pharmacy_office o on o.code = s.pharmacy_code
                where s.reported_at >= ? group by o.region_code
                """, utc(since));
    }

    public List<Object[]> activeShortagesByMedication(int limit) {
        return jdbc.query("""
                select s.medication_code, count(distinct s.pharmacy_code) as offices
                from shortage_report s where s.status = 'REPORTED'
                group by s.medication_system, s.medication_code
                order by offices desc, s.medication_code limit ?
                """, (rs, row) -> new Object[] {rs.getString(1), rs.getLong(2)}, limit);
    }

    public Map<String, Long> shortagesByMonth(Instant since) {
        return grouped("""
                select to_char(reported_at at time zone '%s', 'YYYY-MM') as month, count(*)
                from shortage_report where reported_at >= ? group by month
                """.formatted(ZONE), utc(since));
    }

    public Map<String, Long> salesByRegion(LocalDate from, LocalDate to) {
        return grouped("""
                select o.region_code, sum(l.quantity) from sales_line l
                join sales_ingestion_batch b on b.id = l.batch_id
                join pharmacy_office o on o.code = b.pharmacy_code
                where b.status = 'ACCEPTED' and b.sales_date between ? and ?
                group by o.region_code
                """, from, to);
    }

    public Map<String, Long> salesByClass(LocalDate from, LocalDate to) {
        return grouped("""
                select m.product_class, sum(l.quantity) as total from sales_line l
                join sales_ingestion_batch b on b.id = l.batch_id
                join medication_catalog m on m.id = l.medication_id
                where b.status = 'ACCEPTED' and b.sales_date between ? and ?
                group by m.product_class order by total desc, m.product_class
                """, from, to);
    }

    public Map<String, Long> salesByMonth(LocalDate from, LocalDate to) {
        return grouped("""
                select to_char(b.sales_date, 'YYYY-MM') as month, sum(l.quantity) from sales_line l
                join sales_ingestion_batch b on b.id = l.batch_id
                where b.status = 'ACCEPTED' and b.sales_date between ? and ?
                group by month
                """, from, to);
    }

    public Map<String, Long> batchesByStatus(LocalDate day) {
        return grouped("select status, count(*) from sales_ingestion_batch where sales_date = ? group by status", day);
    }

    public long countSignalsSince(Instant since) {
        return count("select count(*) from sanitary_signal where detected_at >= ?", utc(since));
    }

    public Map<String, Long> signalsByRegion(Instant since) {
        return grouped("select region_code, count(*) from sanitary_signal where detected_at >= ? group by region_code",
                utc(since));
    }

    public long countPharmacovigilanceSince(Instant since) {
        return count("select count(*) from pharmacovigilance_report where reported_at >= ?", utc(since));
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    private Map<String, Long> grouped(String sql, Object... args) {
        var result = new LinkedHashMap<String, Long>();
        jdbc.query(sql, rs -> {
            result.put(rs.getString(1), rs.getLong(2));
        }, args);
        return result;
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
