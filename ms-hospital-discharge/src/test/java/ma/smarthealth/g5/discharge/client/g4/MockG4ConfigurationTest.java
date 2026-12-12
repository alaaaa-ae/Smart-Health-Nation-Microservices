package ma.smarthealth.g5.discharge.client.g4;

import org.junit.jupiter.api.Test;
import ma.smarthealth.g5.discharge.client.G4DpiClient;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class MockG4ConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(MockG4Configuration.class);

    @Test void requiresExplicitMockModeAndDevOrTestProfile() {
        runner.withPropertyValues("discharge.g4.mode=mock").run(ctx -> assertThat(ctx).doesNotHaveBean(G4DpiClient.class));
        runner.withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles("dev")).run(ctx -> assertThat(ctx).doesNotHaveBean(G4DpiClient.class));
        for (String profile : new String[]{"dev", "test"}) {
            runner.withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles(profile))
                    .withPropertyValues("discharge.g4.mode=mock").run(ctx -> assertThat(ctx).hasSingleBean(G4DpiClient.class));
        }
    }

    @Test void productionProfilesDisableMockEvenWhenDevIsAlsoSet() {
        for (String profile : new String[]{"prod", "production"}) {
            runner.withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles("dev", profile))
                    .withPropertyValues("discharge.g4.mode=mock").run(ctx -> assertThat(ctx).doesNotHaveBean(G4DpiClient.class));
        }
    }
}
