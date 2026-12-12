package ma.smarthealth.g5.portal.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
@ConditionalOnProperty(name = "app.g4.mode", havingValue = "fhir")
public class G4ClientConfiguration {
    @Bean
    RestClient g4RestClient(@Value("${app.g4.base-url}") String baseUrl) {
        return RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("Accept", "application/fhir+json, application/json")
                .build();
    }
}
