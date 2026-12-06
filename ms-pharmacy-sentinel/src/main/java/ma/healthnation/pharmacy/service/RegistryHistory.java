package ma.healthnation.pharmacy.service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistryHistory {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public RegistryHistory(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional
    public <T> T writeAs(Jwt jwt, Supplier<T> mutation) {
        String uid = jwt.getClaimAsString("uid");
        String subject = jwt.getSubject();
        String actor = uid != null && !uid.isBlank() ? uid : subject;
        jdbc.queryForObject("SELECT set_config('pharmacy.registry_actor', ?, true)", String.class,
                actor == null ? "system" : actor);
        return mutation.get();
    }

    public List<Entry> list(String kind, String id) {
        return jdbc.query("""
                SELECT id, actor, operation, occurred_at, previous_values::text, current_values::text
                FROM pharmacy_registry_history WHERE registry_kind = ? AND registry_id = ?
                ORDER BY id DESC
                """, (rs, index) -> new Entry(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getObject(4, OffsetDateTime.class), parse(rs.getString(5)), parse(rs.getString(6))), kind, id);
    }

    private JsonNode parse(String value) {
        if (value == null) return null;
        try {
            return json.readTree(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Historique du référentiel illisible.", failure);
        }
    }

    public record Entry(long id, String actor, String operation, OffsetDateTime occurredAt,
                        JsonNode previousValues, JsonNode currentValues) {}
}
