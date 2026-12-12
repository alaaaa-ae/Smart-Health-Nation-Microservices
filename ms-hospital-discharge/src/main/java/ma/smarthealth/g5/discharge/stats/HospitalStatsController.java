package ma.smarthealth.g5.discharge.stats;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Machine-to-machine supervision endpoint for the Health Data Hub. */
@RestController
@RequestMapping("/api/v1/discharge")
public class HospitalStatsController {
    private final HospitalStatsService stats;

    public HospitalStatsController(HospitalStatsService stats) {
        this.stats = stats;
    }

    @GetMapping(value = "/stats", produces = "application/json")
    public ObjectNode stats() {
        return stats.snapshot();
    }
}
