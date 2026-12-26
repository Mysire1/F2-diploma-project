package chnu.edu.distribution.adapter.in.scheduling;

import chnu.edu.distribution.application.DistributionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DistributionScheduler {

    private static final Logger log = LoggerFactory.getLogger(DistributionScheduler.class);

    private final DistributionService distributions;

    public DistributionScheduler(DistributionService distributions) {
        this.distributions = distributions;
    }

    @Scheduled(fixedDelayString = "${distribution.poll-interval:1s}")
    public void tick() {
        try {
            distributions.prepareRegisters();
        } catch (RuntimeException e) {
            log.warn("Holder register round failed, will retry: {}", e.getClass().getSimpleName());
        }
        try {
            distributions.payPending();
        } catch (RuntimeException e) {
            log.warn("Payout round failed, will retry: {}", e.getClass().getSimpleName());
        }
    }
}
