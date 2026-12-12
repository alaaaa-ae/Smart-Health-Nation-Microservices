package ma.healthnation.pharmacy.service;

import java.util.List;
import java.util.Optional;

/** Pure statistics of the detection rules, kept apart so they can be unit tested without a database. */
final class AnomalyDetector {
    private AnomalyDetector() {}

    /**
     * Sales spike: z-score of the observed week against the previous weeks.
     * No signal when the history is too short (fewer than {@code minWeeks} weeks with sales), when it
     * has no variation, when the week is below {@code minRatio} times the mean or the z-score is below
     * {@code threshold}. This keeps false positives low on thin data.
     */
    static Optional<Spike> spike(List<Long> history, long observed, int minWeeks, double minRatio, double threshold) {
        if (history.stream().filter(week -> week > 0).count() < minWeeks || history.size() < 2) {
            return Optional.empty();
        }
        double mean = history.stream().mapToLong(Long::longValue).average().orElse(0);
        double variance = history.stream().mapToDouble(week -> (week - mean) * (week - mean)).sum()
                / (history.size() - 1);
        double sd = Math.sqrt(variance);
        if (sd == 0 || observed < minRatio * mean) return Optional.empty();
        double z = (observed - mean) / sd;
        return z >= threshold ? Optional.of(new Spike(mean, round(z))) : Optional.empty();
    }

    static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    record Spike(double expected, double zScore) {}
}
