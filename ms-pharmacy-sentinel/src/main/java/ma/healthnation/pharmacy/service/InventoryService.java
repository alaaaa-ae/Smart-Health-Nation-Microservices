package ma.healthnation.pharmacy.service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver.Actor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InventoryService {
    private final JdbcTemplate db;
    private final InventoryShortageSynchronizer shortageSynchronizer;

    public InventoryService(JdbcTemplate db, InventoryShortageSynchronizer shortageSynchronizer) {
        this.db = db;
        this.shortageSynchronizer = shortageSynchronizer;
    }

    public List<Stock> list(String office) {
        return db.query("""
            SELECT m.id, m.system, m.code, m.brand_name, m.dispensing_unit, m.active,
                   m.international_nonproprietary_name, m.strength, m.pharmaceutical_form,
                   m.product_class, m.ordonnance_requise,
                   i.quantity, i.reorder_threshold, i.updated_at
            FROM medication_catalog m LEFT JOIN pharmacy_inventory i
                ON i.medication_id = m.id AND i.pharmacy_code = ?
            WHERE m.active OR i.medication_id IS NOT NULL
            ORDER BY m.brand_name, m.system, m.code
            """, (row, index) -> new Stock(row.getObject("id", UUID.class),
                row.getString("system"), row.getString("code"), row.getString("brand_name"),
                row.getString("dispensing_unit"), row.getBoolean("active"),
                row.getString("international_nonproprietary_name"), row.getString("strength"),
                row.getString("pharmaceutical_form"), row.getString("product_class"), row.getBoolean("ordonnance_requise"),
                row.getObject("quantity", Long.class), row.getObject("reorder_threshold", Long.class),
                row.getObject("updated_at", OffsetDateTime.class)), office);
    }

    public List<Movement> history(String office, UUID medication) {
        return db.query("""
            SELECT kind, previous_quantity, new_quantity, reason, actor_uid, occurred_at
            FROM pharmacy_inventory_movement WHERE pharmacy_code = ? AND medication_id = ?
            ORDER BY id DESC
            """, (row, index) -> new Movement(row.getString("kind"),
                row.getObject("previous_quantity", Long.class), row.getLong("new_quantity"),
                row.getString("reason"), row.getString("actor_uid"),
                row.getObject("occurred_at", OffsetDateTime.class)), office, medication);
    }

    public List<JournalEntry> journal(String office) {
        return db.query("""
            SELECT v.id, v.kind, v.previous_quantity, v.new_quantity, v.reason, v.actor_uid,
                   v.occurred_at, v.dispensation_id, m.brand_name, m.code, m.dispensing_unit
            FROM pharmacy_inventory_movement v JOIN medication_catalog m ON m.id = v.medication_id
            WHERE v.pharmacy_code = ? ORDER BY v.occurred_at DESC, v.id DESC
            """, (row, index) -> new JournalEntry(row.getLong("id"), row.getString("kind"),
                row.getLong("new_quantity") - row.getLong("previous_quantity"), row.getLong("new_quantity"),
                row.getString("reason"), row.getString("actor_uid"), row.getObject("occurred_at", OffsetDateTime.class),
                row.getObject("dispensation_id", UUID.class), row.getString("brand_name"),
                row.getString("code"), row.getString("dispensing_unit")), office);
    }

    @Transactional
    public Movement record(Actor actor, UUID medication, Kind kind, long quantity, String reason) {
        String office = actor.officeCode();
        String note = reason == null || reason.isBlank() ? null : reason.strip();
        if (quantity < 0 || (kind == Kind.RESTOCK && quantity == 0) || (kind == Kind.CORRECTION && note == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vérifiez la quantité et renseignez le motif d’une correction.");
        }
        var products = db.queryForList("SELECT active FROM medication_catalog WHERE id = ? FOR SHARE", Boolean.class, medication);
        if (products.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Médicament introuvable.");
        if (!products.getFirst() && kind != Kind.CORRECTION) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ce médicament est désactivé.");
        }

        OffsetDateTime now = OffsetDateTime.now(java.time.ZoneOffset.UTC);
        Long previous = null;
        long next = quantity;
        if (kind == Kind.INITIAL) {
            int inserted = db.update("""
                INSERT INTO pharmacy_inventory (pharmacy_code, medication_id, quantity, updated_at)
                VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, office, medication, quantity, now);
            if (inserted == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Le stock est déjà initialisé.");
        } else {
            var balances = db.queryForList("""
                SELECT quantity FROM pharmacy_inventory
                WHERE pharmacy_code = ? AND medication_id = ? FOR UPDATE
                """, Long.class, office, medication);
            if (balances.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Initialisez d’abord le stock.");
            previous = balances.getFirst();
            if (kind == Kind.RESTOCK) {
                if (quantity > Long.MAX_VALUE - previous) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quantité trop élevée.");
                }
                next = previous + quantity;
            }
            now = OffsetDateTime.now(java.time.ZoneOffset.UTC);
            db.update("""
                UPDATE pharmacy_inventory SET quantity = ?, updated_at = ?
                WHERE pharmacy_code = ? AND medication_id = ?
                """, next, now, office, medication);
        }

        db.update("""
            INSERT INTO pharmacy_inventory_movement
                (pharmacy_code, medication_id, kind, previous_quantity, new_quantity, reason, actor_uid, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """, office, medication, kind.name(), previous, next, note, actor.uid(), now);
        shortageSynchronizer.synchronize(office, medication, actor.uid(), now.toInstant());
        return new Movement(kind.name(), previous, next, note, actor.uid(), now);
    }

    @Transactional
    public long updateThreshold(Actor actor, UUID medication, long threshold) {
        if (threshold < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le seuil doit être positif ou nul.");
        String office = actor.officeCode();
        OffsetDateTime now = OffsetDateTime.now(java.time.ZoneOffset.UTC);
        int updated = db.update("""
                UPDATE pharmacy_inventory SET reorder_threshold = ?
                WHERE pharmacy_code = ? AND medication_id = ?
                """, threshold, office, medication);
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Initialisez d’abord le stock de ce médicament.");
        shortageSynchronizer.synchronize(office, medication, actor.uid(), now.toInstant());
        return threshold;
    }

    public enum Kind { INITIAL, RESTOCK, CORRECTION }

    public record Stock(UUID medicationId, String system, String code, String name, String unit,
                        boolean active, String ingredient, String strength, String form, String productClass,
                        boolean prescriptionRequired, Long quantity, Long reorderThreshold, OffsetDateTime updatedAt) {
        public String status() {
            if (quantity == null) return "UNKNOWN";
            if (quantity == 0) return "OUT_OF_STOCK";
            if (reorderThreshold != null && reorderThreshold > 0 && quantity <= reorderThreshold) return "LOW_STOCK";
            return "AVAILABLE";
        }

        @com.fasterxml.jackson.annotation.JsonProperty("status")
        public String getStatus() { return status(); }
    }

    public record Movement(String kind, Long previousQuantity, long newQuantity, String reason,
                           String actorUid, OffsetDateTime occurredAt) {}

    public record JournalEntry(long id, String kind, long variation, long newQuantity, String reason,
                               String actorUid, OffsetDateTime occurredAt, UUID dispensationId,
                               String name, String code, String unit) {}
}
