package chnu.edu.scoring.adapter.in.web;

import chnu.edu.scoring.application.ScoringService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ScoringController {

    private final ScoringService scoring;

    public ScoringController(ScoringService scoring) {
        this.scoring = scoring;
    }

    @PutMapping("/api/v1/campaigns/{campaignId}/scoring-profile")
    @PreAuthorize("hasRole('admin')")
    ScoringDtos.ScoringProfile putProfile(@PathVariable UUID campaignId,
                                          @Valid @RequestBody ScoringDtos.ScoringProfileRequest request) {
        return ScoringDtos.ScoringProfile.of(scoring.saveProfile(campaignId, request.toInput()));
    }

    @GetMapping("/api/v1/campaigns/{campaignId}/assessment")
    @PreAuthorize("hasAnyRole('investor', 'issuer', 'admin')")
    ScoringDtos.CampaignAssessment assessment(@PathVariable UUID campaignId) {
        return ScoringDtos.CampaignAssessment.of(scoring.assess(campaignId), scoring.model().weights());
    }

    @GetMapping("/internal/v1/assessments")
    @PreAuthorize("hasRole('service')")
    ScoringDtos.CampaignOfferList fundraising() {
        return new ScoringDtos.CampaignOfferList(scoring.fundraisingOffers().stream()
                .map(ScoringDtos.CampaignOffer::of).toList());
    }
}
