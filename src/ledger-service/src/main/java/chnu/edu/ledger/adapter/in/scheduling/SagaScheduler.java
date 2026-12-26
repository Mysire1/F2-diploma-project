package chnu.edu.ledger.adapter.in.scheduling;

import chnu.edu.ledger.application.InvestmentSagaOrchestrator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class SagaScheduler {

    static final int BATCH = 10;
    private static final Logger log = LoggerFactory.getLogger(SagaScheduler.class);

    private final InvestmentSagaOrchestrator orchestrator;

    public SagaScheduler(InvestmentSagaOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @Scheduled(fixedDelayString = "${ledger.saga.poll-interval:500ms}")
    public void tick() {
        try {
            while (orchestrator.requestDuePayments(BATCH) == BATCH) {
                log.debug("More sagas are due for a payment request");
            }
        } catch (RuntimeException e) {
            log.warn("Payment request round failed, will retry: {}", e.getClass().getSimpleName());
        }
        try {
            while (orchestrator.expireOverdue(BATCH) == BATCH) {
                log.debug("More sagas are past their payment deadline");
            }
        } catch (RuntimeException e) {
            log.warn("Saga deadline round failed, will retry: {}", e.getClass().getSimpleName());
        }
    }
}
