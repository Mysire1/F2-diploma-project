package chnu.edu.matching.service.config;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.matching.MatchingEngine;
import chnu.edu.matching.service.adapter.in.websocket.ExecutionsWebSocketHandler;
import chnu.edu.matching.service.adapter.out.ledger.ClientCredentialsTokenProvider;
import chnu.edu.matching.service.adapter.out.ledger.LedgerRestClient;
import chnu.edu.matching.service.adapter.out.ledger.ServiceTokenProvider;
import chnu.edu.matching.service.application.CommandProcessor;
import chnu.edu.matching.service.application.order.CancelRequests;
import chnu.edu.matching.service.application.order.OrderService;
import chnu.edu.matching.service.application.port.CommandJournal;
import chnu.edu.matching.service.application.port.EventPublisher;
import chnu.edu.matching.service.application.port.LedgerReservations;
import chnu.edu.matching.service.application.port.SnapshotStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Clock;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

@Configuration
@EnableConfigurationProperties(MatchingProperties.class)
public class MatchingConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    UuidV7Generator uuidV7Generator(Clock clock) {
        return new UuidV7Generator(clock);
    }

    @Bean
    MatchingEngine matchingEngine() {
        return new MatchingEngine();
    }

    @Bean
    CommandProcessor commandProcessor(MatchingEngine engine, SnapshotStore snapshots, EventPublisher publisher,
                                      Clock clock, MatchingProperties properties) {
        return new CommandProcessor(engine, snapshots, publisher, clock, properties.snapshot().everyCommands(),
                properties.snapshot().interval(), properties.deduplicationWindow());
    }

    /** Готовність до прийому трафіку: розділи журналу призначено й дочитано (група {@code readiness}). */
    @Bean
    HealthIndicator matchingEngineHealthIndicator(CommandProcessor processor) {
        return () -> processor.isReady() ? Health.up().build() : Health.outOfService().build();
    }

    @Bean
    CancelRequests cancelRequests(CommandProcessor processor) {
        CancelRequests cancels = new CancelRequests();
        processor.addListener(cancels);
        return cancels;
    }

    @Bean
    OrderService orderService(LedgerReservations ledger, CommandJournal journal, CancelRequests cancels, Clock clock,
                              MatchingProperties properties) {
        return new OrderService(ledger, journal, cancels, clock, properties.api().cancelTimeout());
    }

    @Bean
    ExecutionsWebSocketHandler executionsWebSocketHandler(CommandProcessor processor, ObjectMapper objectMapper) {
        ExecutionsWebSocketHandler handler = new ExecutionsWebSocketHandler(processor, objectMapper);
        processor.addListener(handler);
        return handler;
    }

    /**
     * Circuit Breaker клієнта Ledger (SRS-NFR-REL-06): розмикається за частки помилок ≥ 50 % у вікні з 20
     * викликів; помилками вважаються лише тайм-аути, мережеві збої та 5xx, а не відмова 422.
     */
    @Bean
    CircuitBreaker ledgerCircuitBreaker(CircuitBreakerRegistry registry) {
        return registry.circuitBreaker("ledger", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(20)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(5))
                .recordExceptions(ResourceAccessException.class, HttpServerErrorException.class)
                .build());
    }

    @Bean
    ServiceTokenProvider serviceTokenProvider(ClientRegistrationRepository registrations,
                                              OAuth2AuthorizedClientService authorizedClients,
                                              MatchingProperties properties) {
        AuthorizedClientServiceOAuth2AuthorizedClientManager manager =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
        return new ClientCredentialsTokenProvider(manager, properties.ledger().clientRegistration());
    }

    @Bean(destroyMethod = "close")
    LedgerRestClient ledgerRestClient(ServiceTokenProvider tokens, CircuitBreaker ledgerCircuitBreaker,
                                      MatchingProperties properties) {
        return new LedgerRestClient(properties.ledger().baseUrl(), tokens, ledgerCircuitBreaker,
                properties.ledger().retryBaseDelay());
    }

    /** Журнал команд зберігається без обмеження строку: відновлення дочитує його від знімка (ADR-002). */
    @Bean
    NewTopic ordersCommandsTopic(MatchingProperties properties) {
        return TopicBuilder.name(properties.topics().commands())
                .partitions(properties.topics().partitions())
                .replicas(properties.topics().replicationFactor())
                .config(TopicConfig.RETENTION_MS_CONFIG, "-1")
                .build();
    }

    @Bean
    NewTopic ordersCommandsDlqTopic(MatchingProperties properties) {
        return TopicBuilder.name(properties.topics().commandsDlq())
                .partitions(1)
                .replicas(properties.topics().replicationFactor())
                .build();
    }

    @Bean
    NewTopic matchingEventsTopic(MatchingProperties properties) {
        return TopicBuilder.name(properties.topics().events())
                .partitions(properties.topics().partitions())
                .replicas(properties.topics().replicationFactor())
                .build();
    }
}
