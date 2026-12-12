package ma.smarthealth.g5.discharge;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class HospitalDischargeApplication {

    public static void main(String[] args) {
        SpringApplication.run(HospitalDischargeApplication.class, args);
    }
}
