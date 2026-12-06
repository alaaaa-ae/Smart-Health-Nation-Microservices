package ma.healthnation.pharmacy.controller;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import ma.healthnation.pharmacy.entity.PharmacyEntity;
import ma.healthnation.pharmacy.service.PharmacyService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sentinel/public/pharmacies")
public class PublicPharmacyController {
    private final PharmacyService service;

    public PublicPharmacyController(PharmacyService service) {
        this.service = service;
    }

    @GetMapping
    public List<PublicOffice> list(@RequestParam(required = false) String q,
                                   @RequestParam(name = "province_code", required = false) String provinceCode) {
        return service.list(q, provinceCode, null, true).stream().map(PublicOffice::from).toList();
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PublicOffice(String pharmacyId, String name, String address, String provinceCode,
                               BigDecimal latitude, BigDecimal longitude) {
        private static PublicOffice from(PharmacyEntity office) {
            return new PublicOffice(office.code(), office.name(), office.address(), office.provinceCode(),
                    office.latitude(), office.longitude());
        }
    }
}
