package ma.smarthealth.g5.discharge.domain;

import ma.smarthealth.g5.discharge.exception.InvalidDischargeTransitionException;

/** Checks status pairs only; callers must enforce authorization and business preconditions. */
public final class DischargeStatusTransitionPolicy {
    private DischargeStatusTransitionPolicy() {}

    public static boolean isAllowed(DischargeStatus current, DischargeStatus target) {
        if (current == null || target == null) {
            return false;
        }
        return switch (current) {
            case PREPARING -> target == DischargeStatus.WAITING_MEDICAL_VALIDATION
                    || target == DischargeStatus.CANCELLED;
            case WAITING_MEDICAL_VALIDATION -> target == DischargeStatus.PREPARING
                    || target == DischargeStatus.WAITING_DEPARTURE
                    || target == DischargeStatus.CANCELLED;
            case WAITING_DEPARTURE -> target == DischargeStatus.WAITING_PUBLICATION;
            case WAITING_PUBLICATION -> target == DischargeStatus.PUBLISHED;
            case WAITING_G4_SYNC -> target == DischargeStatus.WAITING_PUBLICATION
                    || target == DischargeStatus.PUBLISHED;
            case PUBLISHED, COMPLETED, CANCELLED -> false;
        };
    }

    public static void requireAllowed(DischargeStatus current, DischargeStatus target) {
        if (!isAllowed(current, target)) {
            throw new InvalidDischargeTransitionException(current, target);
        }
    }

    /** Null is not a status and cannot be classified as terminal. */
    public static boolean isTerminal(DischargeStatus status) {
        if (status == null) {
            throw new IllegalArgumentException("Discharge status must not be null");
        }
        return status == DischargeStatus.PUBLISHED || status == DischargeStatus.COMPLETED
                || status == DischargeStatus.CANCELLED;
    }
}
