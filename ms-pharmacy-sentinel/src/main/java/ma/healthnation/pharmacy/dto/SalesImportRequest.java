package ma.healthnation.pharmacy.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

/**
 * Daily de-identified sales of the caller's office. The office comes from the token, never from
 * this body. Lines are checked one by one by the service so that every error can be reported
 * against its line number.
 */
public record SalesImportRequest(
        @NotNull LocalDate salesDate,
        @NotNull @Size(min = 1, max = 500) List<Line> lines) {

    public record Line(String system, String code, Long quantity) {}
}
