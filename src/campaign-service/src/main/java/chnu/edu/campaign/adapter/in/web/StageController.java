package chnu.edu.campaign.adapter.in.web;

import chnu.edu.campaign.adapter.in.web.Responses.WorkStageResponse;
import chnu.edu.campaign.application.StageService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** {@code decideStage} (API-REQ-04): рішення лише призначеного верифікатора ({@code verifier_id = sub}). */
@RestController
public class StageController {

    private final StageService stages;

    public StageController(StageService stages) {
        this.stages = stages;
    }

    @PutMapping("/api/v1/campaigns/{campaignId}/stages/{stageId}/decision")
    @PreAuthorize("hasRole('verifier')")
    public WorkStageResponse decide(@PathVariable UUID campaignId, @PathVariable UUID stageId,
                                    @Valid @RequestBody StageDecisionRequest request,
                                    @AuthenticationPrincipal Jwt jwt) {
        return WorkStageResponse.of(stages.decide(UUID.fromString(jwt.getSubject()), campaignId, stageId,
                request.decision(), request.comment()));
    }
}
