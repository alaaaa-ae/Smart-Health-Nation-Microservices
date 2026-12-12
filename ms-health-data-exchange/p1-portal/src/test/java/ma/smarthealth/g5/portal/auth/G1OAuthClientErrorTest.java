package ma.smarthealth.g5.portal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;

class G1OAuthClientErrorTest {
    @Test
    void extractsOnlyAllowlistedOauthErrorCode() {
        assertThat(G1OAuthClient.oauthErrorCode("{\"error\":\"invalid_grant\",\"error_description\":\"secret-token\"}"))
                .isEqualTo("invalid_grant");
        assertThat(G1OAuthClient.oauthErrorCode("{\"error\":\"private_data\"}"))
                .isEqualTo("unknown_error");
        assertThat(G1OAuthClient.oauthErrorCode("{\"error\":\"invalid_client\"}"))
                .isEqualTo("invalid_client");
        assertThat(G1OAuthClient.oauthErrorCode("x".repeat(4097))).isEqualTo("unknown_error");
        assertThat(G1OAuthClient.oauthErrorCode(null)).isEqualTo("unknown_error");
    }
}
