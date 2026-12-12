package ma.smarthealth.g5.discharge.client.g4;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
/** Requires both an explicit nonproduction profile and explicit mock mode. */
@Configuration(proxyBeanMethods = false)
@Profile("(dev | test) & !local & !mysql & !prod & !production")
@ConditionalOnProperty(prefix = "discharge.g4", name = "mode", havingValue = "mock")
public class MockG4Configuration {
    @Bean
    MockG4DpiClient mockG4DpiClient() { return new MockG4DpiClient(); }
}

