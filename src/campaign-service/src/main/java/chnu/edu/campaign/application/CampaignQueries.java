package chnu.edu.campaign.application;

import chnu.edu.campaign.application.port.CampaignRepository;
import chnu.edu.campaign.application.port.CampaignRepository.CampaignView;
import chnu.edu.campaign.application.port.CampaignRepository.PageKey;
import chnu.edu.campaign.domain.CampaignStatus;
import chnu.edu.campaign.domain.DomainException;
import chnu.edu.campaign.domain.WorkStage;
import java.util.List;
import java.util.UUID;

public final class CampaignQueries {

    private final CampaignRepository repository;

    public CampaignQueries(CampaignRepository repository) {
        this.repository = repository;
    }

    public record Page(List<CampaignView> items, String nextCursor) {
    }

    public record Details(CampaignView view, List<WorkStage> stages) {
    }

    public Details get(UUID viewerId, boolean admin, UUID campaignId) {
        CampaignView view = repository.findCampaignView(campaignId)
                .filter(v -> admin || v.campaign().status() != CampaignStatus.DRAFT
                        || v.campaign().issuerUserId().equals(viewerId))
                .orElseThrow(() -> new DomainException(DomainException.Kind.NOT_FOUND, "campaign-not-found",
                        "Campaign " + campaignId + " not found"));
        return new Details(view, repository.stages(campaignId));
    }

    public Page list(UUID viewerId, boolean admin, CampaignStatus status, String cursor, int limit) {
        PageKey after = cursor == null ? null : InvestmentQueries.decode(cursor);
        List<CampaignView> rows = repository.listCampaigns(viewerId, admin, status, after, limit + 1);
        if (rows.size() <= limit) {
            return new Page(rows, null);
        }
        List<CampaignView> items = rows.subList(0, limit);
        CampaignView last = items.getLast();
        return new Page(List.copyOf(items), InvestmentQueries.encode(new PageKey(last.createdAt(),
                last.campaign().id())));
    }
}
