package chnu.edu.campaign.application.port;

import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.CampaignPlan;
import chnu.edu.campaign.domain.CampaignStatus;
import chnu.edu.campaign.domain.Investment;
import chnu.edu.campaign.domain.InvestmentStatus;
import chnu.edu.campaign.domain.IssuerProfile;
import chnu.edu.campaign.domain.WorkStage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CampaignRepository {

    Optional<Campaign> findCampaign(UUID campaignId);

    Optional<Campaign> lockCampaign(UUID campaignId);

    void insertCampaign(Campaign campaign, Instant now);

    void updateCampaignStatus(Campaign.Transition transition);

    List<Campaign> fundraisingCampaigns();

    Optional<WorkStage> lockStage(UUID campaignId, UUID stageId);

    void insertStage(WorkStage stage);

    void updateStage(WorkStage stage);

    int approvedTrancheBp(UUID campaignId);

    Optional<Investment> findInvestmentByKey(UUID investorId, String idempotencyKey);

    Optional<Investment> findInvestment(UUID investmentId);

    Optional<Investment> lockInvestment(UUID investmentId);

    void insertInvestment(Investment investment);

    void updateInvestment(Investment investment);

    List<Investment> listInvestments(UUID investorId, InvestmentStatus status, PageKey after, int limit);

    long heldAmount(UUID campaignId);

    long confirmedAmount(UUID campaignId);

    boolean markProcessed(String consumerGroup, UUID messageId, Instant now);

    UUID upsertIssuer(UUID userId, IssuerProfile profile, UUID newIssuerId, Instant now);

    void insertTerms(UUID campaignId, CampaignPlan.ContractTerms terms);

    Optional<CampaignView> findCampaignView(UUID campaignId);

    List<CampaignView> listCampaigns(UUID viewerId, boolean admin, CampaignStatus status, PageKey after, int limit);

    List<WorkStage> stages(UUID campaignId);

    void submitStage(WorkStage stage, Instant now);

    record PageKey(Instant createdAt, UUID id) {
    }

    record CampaignView(Campaign campaign, Instant createdAt, long raisedMinor, CampaignPlan.ContractTerms terms,
                        IssuerProfile issuer) {
    }
}
