package chnu.edu.ledger.config;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.ledger.adapter.in.web.WebhookSignatureVerifier;
import chnu.edu.ledger.adapter.out.payment.PaymentProviderClient;
import chnu.edu.ledger.application.InvestmentSagaOrchestrator;
import chnu.edu.ledger.application.SettlementRejectedException;
import chnu.edu.ledger.application.SettlementService;
import chnu.edu.ledger.application.TrancheService;
import chnu.edu.ledger.application.port.EventPublisher;
import chnu.edu.ledger.application.port.LedgerRepository;
import chnu.edu.ledger.application.port.PaymentGateway;
import chnu.edu.ledger.application.port.ProcessedMessages;
import chnu.edu.ledger.application.port.SagaRepository;
import chnu.edu.ledger.application.port.TrancheRepository;
import chnu.edu.ledger.application.port.TransactionRunner;
import com.fasterxml.jackson.core.JsonProcessingException;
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
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
@EnableScheduling
@EnableJpaRepositories(basePackages = "chnu.edu.ledger.adapter.out.persistence", considerNestedRepositories = true)
@EnableConfigurationProperties(LedgerProperties.class)
public class LedgerConfiguration {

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

    @Bean
    SettlementService settlementService(LedgerRepository ledger, ProcessedMessages processed, EventPublisher events,
                                        TransactionRunner transactions, UuidV7Generator ids, Clock clock) {
        return new SettlementService(ledger, processed, events, transactions, ids, clock);
    }

    @Bean
    TrancheService trancheService(LedgerRepository ledger, TrancheRepository tranches, ProcessedMessages processed,
                                  EventPublisher events, TransactionRunner transactions, UuidV7Generator ids,
                                  Clock clock) {
        return new TrancheService(ledger, tranches, processed, events, transactions, ids, clock);
    }

    @Bean
    CircuitBreaker paymentCircuitBreaker(CircuitBreakerRegistry registry) {
        return registry.circuitBreaker("payment-provider", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(20)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .build());
    }

    @Bean
    PaymentGateway paymentGateway(LedgerProperties properties, CircuitBreaker paymentCircuitBreaker) {
        return new PaymentProviderClient(properties.payment().baseUrl(), properties.payment().apiKey(),
                paymentCircuitBreaker);
    }

    @Bean
    InvestmentSagaOrchestrator investmentSagaOrchestrator(SagaRepository sagas, ProcessedMessages processed,
                                                          LedgerRepository ledger,
                                                          EventPublisher events, PaymentGateway payments,
                                                          TransactionRunner transactions, UuidV7Generator ids,
                                                          Clock clock, LedgerProperties properties) {
        return new InvestmentSagaOrchestrator(sagas, processed, ledger, events, payments, transactions, ids, clock,
                properties.saga().paymentDeadline());
    }

    @Bean
    WebhookSignatureVerifier webhookSignatureVerifier(LedgerProperties properties, Clock clock) {
        return new WebhookSignatureVerifier(properties.payment().webhookSecret(),
                properties.payment().webhookTolerance(), clock);
    }

    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxInterval(10_000);
        DefaultErrorHandler handler = new DefaultErrorHandler(backOff);
        handler.addNotRetryableExceptions(JsonProcessingException.class, IllegalArgumentException.class,
                SettlementRejectedException.class);
        return handler;
    }

    @Bean
    NewTopic matchingEventsTopic(LedgerProperties properties) {
        return TopicBuilder.name(properties.topics().matchingEvents()).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic campaignEventsTopic(LedgerProperties properties) {
        return TopicBuilder.name(properties.topics().campaignEvents()).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic ledgerEventsTopic(LedgerProperties properties) {
        return TopicBuilder.name(properties.topics().events()).partitions(3).replicas(1).build();
    }
}
