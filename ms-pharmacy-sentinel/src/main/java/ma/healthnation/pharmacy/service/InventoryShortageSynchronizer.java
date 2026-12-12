package ma.healthnation.pharmacy.service;

import java.time.Instant;
import java.util.UUID;

import ma.healthnation.pharmacy.entity.ShortageAvailability;
import ma.healthnation.pharmacy.entity.ShortageReportEntity;
import ma.healthnation.pharmacy.entity.ShortageSource;
import ma.healthnation.pharmacy.entity.ShortageStatus;
import ma.healthnation.pharmacy.repository.ShortageReportRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps an automatic shortage signal in sync with one pharmacy's stock and threshold. */
@Service
public class InventoryShortageSynchronizer {
    private static final String SYSTEM_ACTOR = "SYSTEM_STOCK_THRESHOLD";

    private final JdbcTemplate db;
    private final ShortageReportRepository reports;

    public InventoryShortageSynchronizer(JdbcTemplate db, ShortageReportRepository reports) {
        this.db = db;
        this.reports = reports;
    }

    @Transactional
    public void synchronize(String pharmacyCode, UUID medicationId, String actorUid, Instant now) {
        String eventActor = actorUid == null || actorUid.isBlank() ? SYSTEM_ACTOR : actorUid;
        var balances = db.query("""
                select m.system, m.code, i.quantity, i.reorder_threshold
                from pharmacy_inventory i
                join medication_catalog m on m.id = i.medication_id
                where i.pharmacy_code = ? and i.medication_id = ?
                for update of i
                """, (row, index) -> new InventoryState(
                row.getString("system"), row.getString("code"), row.getLong("quantity"),
                row.getLong("reorder_threshold")), pharmacyCode, medicationId);
        if (balances.isEmpty()) return;

        var stock = balances.getFirst();
        ShortageAvailability observed = stock.quantity() == 0
                ? ShortageAvailability.OUT_OF_STOCK
                : stock.threshold() > 0 && stock.quantity() <= stock.threshold()
                    ? ShortageAvailability.LOW_STOCK
                    : null;
        var active = reports.findActiveForInventory(pharmacyCode, stock.system(), stock.code());
        if (active.isPresent()) {
            var report = active.get();
            if (report.source() != ShortageSource.AUTOMATIC) return;
            if (observed == null) {
                if (reports.resolveAutomatic(report.id(), eventActor, now)) {
                    reports.appendEvent(report.id(), ShortageStatus.RESOLVED.name(), eventActor, now);
                }
            } else if (report.availability() != observed) {
                reports.updateAutomaticAvailability(report.id(), observed);
                reports.appendEvent(report.id(), "AVAILABILITY_CHANGED", eventActor, now);
            }
            return;
        }

        if (observed != null) {
            var report = new ShortageReportEntity(UUID.randomUUID(), pharmacyCode, stock.system(), stock.code(),
                    observed, ShortageStatus.REPORTED, ShortageSource.AUTOMATIC, eventActor, now, null, null);
            reports.insert(report);
            reports.appendEvent(report.id(), ShortageStatus.REPORTED.name(), eventActor, now);
        }
    }

    @Transactional
    public void reconcileExistingInventory() {
        var inventories = db.query("""
                select pharmacy_code, medication_id
                from pharmacy_inventory
                order by pharmacy_code, medication_id
                """, (row, index) -> new InventoryKey(row.getString("pharmacy_code"),
                row.getObject("medication_id", UUID.class)));
        Instant now = Instant.now();
        for (var inventory : inventories) {
            synchronize(inventory.pharmacyCode(), inventory.medicationId(), SYSTEM_ACTOR, now);
        }
    }

    private record InventoryState(String system, String code, long quantity, long threshold) {}
    private record InventoryKey(String pharmacyCode, UUID medicationId) {}
}
