package ma.smarthealth.g5.discharge.domain;

import ma.smarthealth.g5.discharge.exception.InvalidDischargeTransitionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Map;
import java.util.Set;

import static ma.smarthealth.g5.discharge.domain.DischargeStatus.*;
import static org.assertj.core.api.Assertions.*;

class DischargeStatusTransitionPolicyTest {
    private static final Map<DischargeStatus, Set<DischargeStatus>> EXPECTED = Map.of(
            PREPARING, Set.of(WAITING_MEDICAL_VALIDATION, CANCELLED),
            WAITING_MEDICAL_VALIDATION, Set.of(PREPARING, WAITING_DEPARTURE, CANCELLED),
            WAITING_DEPARTURE, Set.of(WAITING_PUBLICATION),
            WAITING_PUBLICATION, Set.of(PUBLISHED),
            PUBLISHED, Set.of(), WAITING_G4_SYNC, Set.of(WAITING_PUBLICATION, PUBLISHED),
            COMPLETED, Set.of(), CANCELLED, Set.of());

    @Test
    void everyStatusPairMatchesTheContract() {
        for (DischargeStatus current : values()) {
            for (DischargeStatus target : values()) {
                boolean allowed = EXPECTED.get(current).contains(target);
                assertThat(DischargeStatusTransitionPolicy.isAllowed(current, target))
                        .as("%s -> %s", current, target).isEqualTo(allowed);
                if (allowed) {
                    assertThatCode(() -> DischargeStatusTransitionPolicy.requireAllowed(current, target))
                            .doesNotThrowAnyException();
                } else {
                    assertThatThrownBy(() -> DischargeStatusTransitionPolicy.requireAllowed(current, target))
                            .isInstanceOf(InvalidDischargeTransitionException.class)
                            .hasMessageContaining(current.name()).hasMessageContaining(target.name());
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(DischargeStatus.class)
    void nullStatusesAreRejectedAndTerminalClassificationMatchesContract(DischargeStatus status) {
        assertThat(DischargeStatusTransitionPolicy.isAllowed(null, status)).isFalse();
        assertThat(DischargeStatusTransitionPolicy.isAllowed(status, null)).isFalse();
        assertThatThrownBy(() -> DischargeStatusTransitionPolicy.requireAllowed(null, status))
                .isInstanceOf(InvalidDischargeTransitionException.class).hasMessageContaining("null").hasMessageContaining(status.name());
        assertThatThrownBy(() -> DischargeStatusTransitionPolicy.requireAllowed(status, null))
                .isInstanceOf(InvalidDischargeTransitionException.class).hasMessageContaining(status.name()).hasMessageContaining("null");
        assertThat(DischargeStatusTransitionPolicy.isTerminal(status))
                .isEqualTo(status == PUBLISHED || status == COMPLETED || status == CANCELLED);
    }

    @Test
    void bothNullStatusesAreRejected() {
        assertThat(DischargeStatusTransitionPolicy.isAllowed(null, null)).isFalse();
        assertThatThrownBy(() -> DischargeStatusTransitionPolicy.requireAllowed(null, null))
                .isInstanceOf(InvalidDischargeTransitionException.class).hasMessageContaining("null");
        assertThatThrownBy(() -> DischargeStatusTransitionPolicy.isTerminal(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
