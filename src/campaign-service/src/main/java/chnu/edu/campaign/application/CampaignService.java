package chnu.edu.campaign.application;

import chnu.edu.campaign.application.port.CampaignRepository;
import chnu.edu.campaign.application.port.EventPublisher;
import chnu.edu.campaign.application.port.RemainingStore;
import chnu.edu.campaign.application.port.TransactionRunner;
import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.CampaignPlan;
import chnu.edu.campaign.domain.CampaignStatus;
import chnu.edu.campaign.domain.DomainException;
import chnu.edu.campaign.domain.IssuerProfile;
import chnu.edu.campaign.domain.WorkStage;
import chnu.edu.common.id.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public final class CampaignService {

    private final CampaignRepository repository;
    private final RemainingStore remaining;
    private final EventPublisher events;
    private final TransactionRunner transactions;
    private final UuidV7Generator ids;
    private final Clock clock;

    public CampaignService(CampaignRepository repository, RemainingStore remaining, EventPublisher events,
                           TransactionRunner transactions, UuidV7Generator ids, Clock clock) {
        this.ids = ids;
        this.repository = repository;
        this.remaining = remaining;
        this.events = events;
        this.transactions = transactions;
        this.clock = clock;
    }

    public void create(Campaign draft) {
        if (draft.status() != CampaignStatus.DRAFT) {
            throw new IllegalArgumentException("A new campaign must be a DRAFT");
        }
        transactions.inTransaction(() -> {
            repository.insertCampaign(draft, clock.instant());
            return null;
        });
    }

    public CampaignRepository.CampaignView open(UUID issuerUserId, IssuerProfile issuer, CampaignPlan plan) {
        Instant now = clock.instant();
        plan.validate(issuerUserId, now);
        UUID campaignId = ids.next();
        transactions.inTransaction(() -> {
            UUID issuerId = repository.upsertIssuer(issuerUserId, issuer, ids.next(), now);
            repository.insertCampaign(new Campaign(campaignId, issuerId, issuerUserId, plan.title(),
                    plan.contractType(), CampaignStatus.DRAFT, plan.targetAmountMinor(), plan.sharePriceMinor(),
                    plan.fundingDeadline(), 0), now);
            repository.insertTerms(campaignId, plan.terms());
            int seq = 1;
            for (CampaignPlan.StagePlan stage : plan.stages()) {
                repository.insertStage(new WorkStage(ids.next(), campaignId, seq++, stage.title(), stage.trancheBp(),
                        WorkStage.StageStatus.PENDING, stage.verifierId(), null, 0));
            }
            return null;
        });
        return repository.findCampaignView(campaignId).orElseThrow();
    }

    public Campaign.Transition transition(UUID campaignId, CampaignStatus target, UUID actorId, String reason) {
        Campaign.Transition transition = transactions.inTransaction(() -> {
            Campaign campaign = repository.lockCampaign(campaignId).orElseThrow(() -> new DomainException(
                    DomainException.Kind.NOT_FOUND, "campaign-not-found", "Campaign " + campaignId + " not found"));
            Instant now = clock.instant();
            Campaign.Transition next = campaign.transitionTo(target, actorId, reason, now);
            repository.updateCampaignStatus(next);
            events.publish("Campaign", campaignId, "CampaignStatusChanged", Map.of("campaignId", campaignId,
                    "from", next.from().name(), "to", next.to().name(), "actorId", actorId,
                    "title", campaign.title(), "sharePriceMinor", campaign.sharePriceMinor(),
                    "issuerUserId", campaign.issuerUserId()));
            return next;
        });
        if (target == CampaignStatus.FUNDRAISING) {
            Campaign campaign = repository.findCampaign(campaignId).orElseThrow();
            remaining.initialize(campaignId, campaign.targetAmountMinor() - repository.heldAmount(campaignId));
        }
        return transition;
    }
}
