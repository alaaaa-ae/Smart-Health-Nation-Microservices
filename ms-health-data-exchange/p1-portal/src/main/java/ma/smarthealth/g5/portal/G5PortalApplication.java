package ma.smarthealth.g5.portal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class G5PortalApplication {
    public static void main(String[] args) {
        // Stored timestamps are UTC wall-clock values (LocalDateTime.now(ZoneOffset.UTC)) and Hibernate uses
        // hibernate.jdbc.time_zone=UTC: a non-UTC JVM zone shifted them when read back (expiries an hour late).
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        SpringApplication.run(G5PortalApplication.class, args);
    }
}
