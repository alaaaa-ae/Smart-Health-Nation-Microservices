package ma.smarthealth.g5.portal.exchange;

import java.util.List;
import ma.smarthealth.g5.portal.security.UserContext;

public interface G4ExchangeDocumentClient {
    List<SharedDocument> findDocument(ExchangeRequest request, String documentCategory, UserContext user);

    SharedDocumentContent readDocument(ExchangeRequest request, String documentReference, UserContext user);

    default boolean checksAuthorizationOnDocumentRead() {
        return false;
    }

    default boolean supportsEmergencyAuthorization() {
        return false;
    }
}
