package ma.healthnation.pharmacy.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Thresholds of the sanitary signal detection (pharmacy.surveillance.*), tunable without recompiling. */
@ConfigurationProperties("pharmacy.surveillance")
public record SurveillanceSettings(
        Double spikeZThreshold,
        Double spikeMinRatio,
        Integer historyWeeks,
        Integer minHistoryWeeks,
        Integer shortageClusterMinOffices,
        Integer participationThresholdPercent) {

    public SurveillanceSettings {
        spikeZThreshold = spikeZThreshold == null ? 3.0 : spikeZThreshold;
        spikeMinRatio = spikeMinRatio == null ? 1.5 : spikeMinRatio;
        historyWeeks = historyWeeks == null ? 8 : historyWeeks;
        minHistoryWeeks = minHistoryWeeks == null ? 4 : minHistoryWeeks;
        shortageClusterMinOffices = shortageClusterMinOffices == null ? 5 : shortageClusterMinOffices;
        participationThresholdPercent = participationThresholdPercent == null ? 50 : participationThresholdPercent;
    }

    public static SurveillanceSettings defaults() {
        return new SurveillanceSettings(null, null, null, null, null, null);
    }

    @Configuration
    @EnableConfigurationProperties(SurveillanceSettings.class)
    static class Registration {}
}
