package chnu.edu.scoring.config;

import chnu.edu.scoring.adapter.out.riskdata.FixtureRiskData;
import chnu.edu.scoring.adapter.out.riskdata.TimeLimitedRiskSources;
import chnu.edu.scoring.application.ScoringService;
import chnu.edu.scoring.application.port.ScoringRepository;
import chnu.edu.scoring.application.port.TransactionRunner;
import chnu.edu.scoring.domain.Assessment;
import chnu.edu.scoring.domain.ScoringModel;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.function.Supplier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
@EnableConfigurationProperties(ScoringProperties.class)
public class ScoringConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    TransactionRunner transactionRunner(TransactionTemplate transactions) {
        return new TransactionRunner() {
            @Override
            public <T> T inTransaction(Supplier<T> work) {
                return transactions.execute(status -> work.get());
            }
        };
    }

    @Bean(destroyMethod = "close")
    TimeLimitedRiskSources riskSources(ScoringProperties properties, ResourceLoader resources,
                                       ObjectMapper objectMapper) {
        ScoringProperties.RiskData riskData = properties.riskData();
        FixtureRiskData fixtures = new FixtureRiskData(resources.getResource(riskData.fixtures()), objectMapper);
        return new TimeLimitedRiskSources(fixtures, riskData.timeout(), riskData.latency());
    }

    @Bean
    ScoringService scoringService(ScoringRepository repository, TimeLimitedRiskSources riskSources,
                                  TransactionRunner transactions, Clock clock, ScoringProperties properties) {
        ScoringProperties.Simulation simulation = properties.simulation();
        Assessment.SimulationSettings settings = new Assessment.SimulationSettings(simulation.volumeVolatilityBp(),
                simulation.priceVolatilityBp(), simulation.maxDefaultProbabilityBp(), simulation.recoveryRateBp(),
                simulation.scenarios());
        return new ScoringService(repository, riskSources, riskSources, transactions, ScoringModel.defaults(),
                settings, clock, properties.cacheTtl());
    }

    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxInterval(10_000);
        DefaultErrorHandler handler = new DefaultErrorHandler(backOff);
        handler.addNotRetryableExceptions(JsonProcessingException.class, IllegalArgumentException.class);
        return handler;
    }
}
