package ma.healthnation.pharmacy.config;

import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("pharmacy.dispensation")
public record DispensationSettings(String identityUrl, String dpiUrl, String billingUrl,
                            java.util.Map<String, String> offices, java.util.Map<String, java.math.BigDecimal> prices, java.util.Map<String, String> productCodes) {
    public Optional<String> office(String uid) {
        return Optional.ofNullable(offices).map(mapping -> mapping.get(uid));
    }

    public String productCode(String label) {
        return productCodes == null ? null : productCodes.get(label);
    }

    public java.math.BigDecimal price(String medicationCode) {
        return prices == null ? null : prices.get(medicationCode);
    }
}
