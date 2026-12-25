package chnu.edu.distribution.config;

import io.micrometer.observation.ObservationRegistry;
import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.distribution.adapter.out.ledger.ClientCredentialsTokenProvider;
import chnu.edu.distribution.adapter.out.ledger.LedgerHoldersClient;
import chnu.edu.distribution.adapter.out.ledger.ServiceTokenProvider;
import chnu.edu.distribution.adapter.out.psp.PspPayoutClient;
import chnu.edu.distribution.application.DistributionService;
import chnu.edu.distribution.application.port.DistributionRepository;
import chnu.edu.distribution.application.port.EventPublisher;
import chnu.edu.distribution.application.port.HolderRegister;
import chnu.edu.distribution.application.port.PayoutGateway;
import chnu.edu.distribution.application.port.TransactionRunner;
import tools.jackson.core.JacksonException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(DistributionProperties.class)
public class DistributionConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    UuidV7Generator uuidV7Generator(Clock clock) {
        return new UuidV7Generator(clock);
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

    private static CircuitBreaker breaker(CircuitBreakerRegistry registry, String name) {
        return registry.circuitBreaker(name, CircuitBreakerConfig.custom()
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
                                              DistributionProperties properties) {
        AuthorizedClientServiceOAuth2AuthorizedClientManager manager =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
        return new ClientCredentialsTokenProvider(manager, properties.ledger().clientRegistration());
    }

    @Bean
    HolderRegister holderRegister(DistributionProperties properties, ServiceTokenProvider tokens,
                                  CircuitBreakerRegistry registry, ObservationRegistry observations) {
        return new LedgerHoldersClient(properties.ledger().baseUrl(), tokens, breaker(registry, "ledger"),
                observations);
    }

    @Bean
    PayoutGateway payoutGateway(DistributionProperties properties, CircuitBreakerRegistry registry,
                                ObservationRegistry observations) {
        return new PspPayoutClient(properties.psp().baseUrl(), properties.psp().apiKey(),
                breaker(registry, "payment-provider"), observations);
    }

    @Bean
    DistributionService distributionService(DistributionRepository repository, HolderRegister register,
                                            PayoutGateway payouts, EventPublisher events,
                                            TransactionRunner transactions, UuidV7Generator ids, Clock clock) {
        return new DistributionService(repository, register, payouts, events, transactions, ids, clock);
    }

    @Bean
    NewTopic distributionEventsTopic(DistributionProperties properties) {
        return TopicBuilder.name(properties.topics().events()).partitions(3).replicas(1).build();
    }

    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxInterval(10_000);
        DefaultErrorHandler handler = new DefaultErrorHandler(backOff);
        handler.addNotRetryableExceptions(JacksonException.class, IllegalArgumentException.class);
        return handler;
    }
}
