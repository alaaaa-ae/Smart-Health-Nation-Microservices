package ma.smarthealth.g5.portal.exchange;

import java.util.List;

public record ExchangeOptions(
        List<String> sourceHospitalIds,
        List<String> documentCategories,
        boolean patientConsentEnabled,
        boolean emergencyAccessAvailable) {
}
