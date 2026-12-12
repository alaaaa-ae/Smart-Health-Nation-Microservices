package ma.healthnation.pharmacy.service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.Instant;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InventoryDebitService {
    private final JdbcTemplate db;
    private final InventoryShortageSynchronizer shortageSynchronizer;

    public InventoryDebitService(JdbcTemplate db, InventoryShortageSynchronizer shortageSynchronizer) {
        this.db = db;
        this.shortageSynchronizer = shortageSynchronizer;
    }

    @Transactional
    public Result debit(UUID dispensationId, String officeCode, String actorUid, List<Line> lines) {
        if (dispensationId == null || officeCode == null || officeCode.isBlank()
                || actorUid == null || actorUid.isBlank() || lines == null || lines.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Délivrance incomplète.");
        }

        var quantities = new TreeMap<UUID, Long>();
        for (Line line : lines) {
            if (line == null || line.medicationId() == null || line.quantity() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chaque quantité délivrée doit être positive.");
            }
            try {
                quantities.merge(line.medicationId(), line.quantity(), Math::addExact);
            } catch (ArithmeticException overflow) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quantité délivrée trop élevée.");
            }
        }
        var payload = quantities.entrySet().stream()
                .map(entry -> entry.getKey() + ":" + entry.getValue()).collect(Collectors.joining(","));
        int inserted = db.update("""
            INSERT INTO pharmacy_inventory_debit (dispensation_id, pharmacy_code, request_lines)
            VALUES (?, ?, ?) ON CONFLICT (dispensation_id) DO NOTHING
            """, dispensationId, officeCode, payload);
        if (inserted == 0) {
            Boolean matches = db.queryForObject("""
                SELECT pharmacy_code = ? AND request_lines = ? FROM pharmacy_inventory_debit
                WHERE dispensation_id = ?
                """, Boolean.class, officeCode, payload, dispensationId);
            if (!Boolean.TRUE.equals(matches)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Cette référence de délivrance a un autre contenu.");
            }
            return Result.REPLAYED;
        }

        var now = OffsetDateTime.now(ZoneOffset.UTC);
        for (var entry : quantities.entrySet()) {
            UUID medication = entry.getKey();
            long quantity = entry.getValue();
            var balances = db.queryForList("""
                UPDATE pharmacy_inventory
                SET quantity = quantity - ?, updated_at = GREATEST(updated_at, ?)
                WHERE pharmacy_code = ? AND medication_id = ? AND quantity >= ?
                RETURNING quantity
                """, Long.class, quantity, now, officeCode, medication, quantity);
            if (balances.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock inconnu ou insuffisant pour " + medication + ".");
            }
            long balance = balances.getFirst();
            db.update("""
                INSERT INTO pharmacy_inventory_movement
                    (pharmacy_code, medication_id, kind, previous_quantity, new_quantity, actor_uid, occurred_at, dispensation_id)
                VALUES (?, ?, 'DISPENSATION', ?, ?, ?, ?, ?)
                """, officeCode, medication, balance + quantity, balance, actorUid, OffsetDateTime.now(ZoneOffset.UTC), dispensationId);
            shortageSynchronizer.synchronize(officeCode, medication, actorUid, Instant.now());
        }
        return Result.APPLIED;
    }

    public record Line(UUID medicationId, long quantity) {}
    public enum Result { APPLIED, REPLAYED }
}
