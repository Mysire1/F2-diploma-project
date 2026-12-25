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

    public WorkStage submit(UUID issuerUserId, UUID campaignId, UUID stageId) {
        return transactions.inTransaction(() -> {
            Campaign campaign = repository.lockCampaign(campaignId)
                    .filter(c -> c.issuerUserId().equals(issuerUserId))
                    .orElseThrow(() -> new DomainException(DomainException.Kind.NOT_FOUND, "stage-not-found",
                            "Stage " + stageId + " not found"));
            WorkStage stage = repository.lockStage(campaignId, stageId).orElseThrow(() -> new DomainException(
                    DomainException.Kind.NOT_FOUND, "stage-not-found", "Stage " + stageId + " not found"));
            if (campaign.status() != CampaignStatus.ESCROW && campaign.status() != CampaignStatus.STAGES_IN_PROGRESS) {
                throw new DomainException(DomainException.Kind.CONFLICT, "campaign-not-in-stages",
                        "Stages of campaign " + campaignId + " cannot be submitted in state " + campaign.status());
            }
            WorkStage.Outcome outcome = stage.submit();
            if (outcome.changed()) {
                repository.submitStage(outcome.stage(), clock.instant());
            }
            return outcome.stage();
        });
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
                        "stageId", stageId, "trancheBp", stage.trancheBp(), "verifierId", verifierId,
                        "cumulativeTrancheBp", repository.approvedTrancheBp(campaignId),
                        "issuerUserId", campaign.issuerUserId()));
            } else {
                events.publish("WorkStage", stageId, "StageRejected", Map.of("campaignId", campaignId,
                        "stageId", stageId, "verifierId", verifierId, "comment", comment));
            }
            return outcome.stage();
        });
    }
}
