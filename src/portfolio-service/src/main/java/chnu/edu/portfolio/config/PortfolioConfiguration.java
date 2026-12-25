package chnu.edu.portfolio.config;

import io.micrometer.observation.ObservationRegistry;
import chnu.edu.portfolio.adapter.out.scoring.ClientCredentialsTokenProvider;
import chnu.edu.portfolio.adapter.out.scoring.ScoringRestClient;
import chnu.edu.portfolio.adapter.out.scoring.ServiceTokenProvider;
import chnu.edu.portfolio.application.PortfolioService;
import chnu.edu.portfolio.application.port.RiskProfileRepository;
import chnu.edu.portfolio.application.port.ScoringGateway;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

@Configuration
@EnableConfigurationProperties(PortfolioProperties.class)
public class PortfolioConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    CircuitBreaker scoringCircuitBreaker(CircuitBreakerRegistry registry) {
        return registry.circuitBreaker("scoring", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(20)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .build());
    }

    @Bean
    ServiceTokenProvider serviceTokenProvider(ClientRegistrationRepository registrations,
                                              OAuth2AuthorizedClientService authorizedClients,
                                              PortfolioProperties properties) {
        AuthorizedClientServiceOAuth2AuthorizedClientManager manager =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
        return new ClientCredentialsTokenProvider(manager, properties.scoring().clientRegistration());
    }

    @Bean
    ScoringGateway scoringGateway(PortfolioProperties properties, ServiceTokenProvider tokens,
                                  CircuitBreaker scoringCircuitBreaker, ObservationRegistry observations) {
        return new ScoringRestClient(properties.scoring().baseUrl(), tokens, scoringCircuitBreaker, observations);
    }

    @Bean
    PortfolioService portfolioService(RiskProfileRepository profiles, ScoringGateway scoring, Clock clock) {
        return new PortfolioService(profiles, scoring, clock);
    }
}
