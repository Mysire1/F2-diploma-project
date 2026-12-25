package chnu.edu.pspstub;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@EnableConfigurationProperties(PspProperties.class)
public class PspStubApplication {

    public static void main(String[] args) {
        SpringApplication.run(PspStubApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    Faults faults(PspProperties properties) {
        return new Faults(properties.faults());
    }
}
