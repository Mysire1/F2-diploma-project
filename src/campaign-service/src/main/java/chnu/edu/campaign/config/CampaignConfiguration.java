package chnu.edu.campaign.config;

import chnu.edu.campaign.application.CampaignQueries;
import chnu.edu.campaign.application.CampaignService;
import chnu.edu.campaign.application.InvestmentQueries;
import chnu.edu.campaign.application.InvestmentService;
import chnu.edu.campaign.application.RemainingReconciler;
import chnu.edu.campaign.application.SagaEventHandler;
import chnu.edu.campaign.application.StageService;
import chnu.edu.campaign.application.port.CampaignRepository;
import chnu.edu.campaign.application.port.EventPublisher;
import chnu.edu.campaign.application.port.RemainingStore;
import chnu.edu.campaign.application.port.TransactionRunner;
import chnu.edu.common.id.UuidV7Generator;
import java.time.Clock;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(CampaignProperties.class)
public class CampaignConfiguration {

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
    InvestmentService investmentService(CampaignRepository repository, RemainingStore remaining, EventPublisher events,
                                        TransactionRunner transactions, UuidV7Generator ids, Clock clock) {
        return new InvestmentService(repository, remaining, events, transactions, ids, clock);
    }

    @Bean
    InvestmentQueries investmentQueries(CampaignRepository repository) {
        return new InvestmentQueries(repository);
    }

    @Bean
    StageService stageService(CampaignRepository repository, EventPublisher events, TransactionRunner transactions,
                              Clock clock) {
        return new StageService(repository, events, transactions, clock);
    }

    @Bean
    CampaignService campaignService(CampaignRepository repository, RemainingStore remaining, EventPublisher events,
                                    TransactionRunner transactions, UuidV7Generator ids, Clock clock) {
        return new CampaignService(repository, remaining, events, transactions, ids, clock);
    }

    @Bean
    CampaignQueries campaignQueries(CampaignRepository repository) {
        return new CampaignQueries(repository);
    }

    @Bean
    SagaEventHandler sagaEventHandler(CampaignRepository repository, RemainingStore remaining, EventPublisher events,
                                      TransactionRunner transactions, Clock clock) {
        return new SagaEventHandler(repository, remaining, events, transactions, clock);
    }

    @Bean
    RemainingReconciler remainingReconciler(CampaignRepository repository, RemainingStore remaining) {
        return new RemainingReconciler(repository, remaining);
    }

    @Bean
    NewTopic campaignEventsTopic(CampaignProperties properties) {
        return TopicBuilder.name(properties.topics().events()).partitions(3).replicas(1).build();
    }

    @Bean
    ReconciliationSchedule reconciliationSchedule(RemainingReconciler reconciler) {
        return new ReconciliationSchedule(reconciler);
    }

    static class ReconciliationSchedule {
        private final RemainingReconciler reconciler;

        ReconciliationSchedule(RemainingReconciler reconciler) {
            this.reconciler = reconciler;
        }

        @EventListener(ApplicationReadyEvent.class)
        void onStart() {
            reconciler.reconcile();
        }

        @Scheduled(fixedDelayString = "${campaign.reconciliation.interval:60s}",
                initialDelayString = "${campaign.reconciliation.interval:60s}")
        void periodically() {
            reconciler.reconcile();
        }
    }
}
