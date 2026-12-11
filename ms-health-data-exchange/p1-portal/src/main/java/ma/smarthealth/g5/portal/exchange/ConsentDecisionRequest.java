package ma.smarthealth.g5.portal.exchange;

import jakarta.validation.constraints.NotNull;

public record ConsentDecisionRequest(@NotNull Boolean accepted) {
}
