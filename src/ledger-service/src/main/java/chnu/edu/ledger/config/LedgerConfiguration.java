package chnu.edu.ledger.config;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.ledger.application.SettlementService;
import chnu.edu.ledger.application.port.EventPublisher;
import chnu.edu.ledger.application.port.LedgerRepository;
import chnu.edu.ledger.application.port.TransactionRunner;
import java.time.Clock;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;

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
    SettlementService settlementService(LedgerRepository ledger, EventPublisher events, TransactionRunner transactions,
                                        UuidV7Generator ids, Clock clock) {
        return new SettlementService(ledger, events, transactions, ids, clock);
    }

    @Bean
    NewTopic ledgerEventsTopic(LedgerProperties properties) {
        return TopicBuilder.name(properties.topics().events()).partitions(3).replicas(1).build();
    }
}
