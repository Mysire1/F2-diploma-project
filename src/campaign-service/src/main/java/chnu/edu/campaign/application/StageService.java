package chnu.edu.campaign.application;

import chnu.edu.campaign.application.port.CampaignRepository;
import chnu.edu.campaign.application.port.EventPublisher;
import chnu.edu.campaign.application.port.TransactionRunner;
import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.CampaignStatus;
import chnu.edu.campaign.domain.DomainException;
import chnu.edu.campaign.domain.WorkStage;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Рішення верифікатора щодо етапу робіт (API-REQ-04, DF-3; SRS-FUN-12): рішення, перехід кампанії в
 * {@code STAGES_IN_PROGRESS} після першого підтвердження і подія {@code StageApproved} фіксуються однією
 * транзакцією; транш вивільняє Ledger & Escrow Service за подією.
 */
public final class StageService {

    private final CampaignRepository repository;
    private final EventPublisher events;
    private final TransactionRunner transactions;
    private final Clock clock;

    public StageService(CampaignRepository repository, EventPublisher events, TransactionRunner transactions,
                        Clock clock) {
        this.repository = repository;
        this.events = events;
        this.transactions = transactions;
        this.clock = clock;
    }

    public WorkStage decide(UUID verifierId, UUID campaignId, UUID stageId, WorkStage.Decision decision,
                            String comment) {
        return transactions.inTransaction(() -> {
            WorkStage stage = repository.lockStage(campaignId, stageId).orElseThrow(() -> new DomainException(
                    DomainException.Kind.NOT_FOUND, "stage-not-found", "Stage " + stageId + " not found"));
            Instant now = clock.instant();
            WorkStage.Outcome outcome = stage.decide(decision, comment, verifierId, now);
            if (!outcome.changed()) {
                return outcome.stage();
            }
            repository.updateStage(outcome.stage());
            if (decision == WorkStage.Decision.APPROVED) {
                Campaign campaign = repository.lockCampaign(campaignId).orElseThrow();
                if (campaign.status() == CampaignStatus.ESCROW) {
                    repository.updateCampaignStatus(campaign.transitionTo(CampaignStatus.STAGES_IN_PROGRESS,
                            verifierId, "first stage approved", now));
                }
                events.publish("WorkStage", stageId, "StageApproved", Map.of("campaignId", campaignId,
                        "stageId", stageId, "trancheBp", stage.trancheBp(), "verifierId", verifierId));
            } else {
                events.publish("WorkStage", stageId, "StageRejected", Map.of("campaignId", campaignId,
                        "stageId", stageId, "verifierId", verifierId, "comment", comment));
            }
            return outcome.stage();
        });
    }
}
