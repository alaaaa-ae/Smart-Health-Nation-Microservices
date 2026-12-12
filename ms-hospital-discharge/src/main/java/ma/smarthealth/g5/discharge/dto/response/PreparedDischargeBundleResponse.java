package ma.smarthealth.g5.discharge.dto.response;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

public record PreparedDischargeBundleResponse(long dischargeId, String status, Instant preparedAt,
        String preparedBy, JsonNode bundle, boolean alreadyPrepared) {
    @Override public String toString() { return "PreparedDischargeBundleResponse[clinical content redacted]"; }
}
