package chnu.edu.portfolio.application.port;

import chnu.edu.portfolio.domain.CampaignOffer;
import java.util.List;

public interface ScoringGateway {

    List<CampaignOffer> fundraisingOffers();
}
