package chnu.edu.campaign.adapter.in.web;

import chnu.edu.campaign.adapter.in.web.CampaignDtos.CampaignDetails;
import chnu.edu.campaign.adapter.in.web.CampaignDtos.CampaignPage;
import chnu.edu.campaign.adapter.in.web.CampaignDtos.CampaignSummary;
import chnu.edu.campaign.adapter.in.web.CampaignDtos.CreateCampaignRequest;
import chnu.edu.campaign.adapter.in.web.CampaignDtos.TransitionRequest;
import chnu.edu.campaign.adapter.in.web.CampaignDtos.TransitionResponse;
import chnu.edu.campaign.application.CampaignQueries;
import chnu.edu.campaign.application.CampaignService;
import chnu.edu.campaign.domain.CampaignStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CampaignController {

    private final CampaignService campaigns;
    private final CampaignQueries queries;

    public CampaignController(CampaignService campaigns, CampaignQueries queries) {
        this.campaigns = campaigns;
        this.queries = queries;
    }

    @PostMapping("/api/v1/campaigns")
    @PreAuthorize("hasRole('issuer')")
    public ResponseEntity<CampaignDetails> create(@Valid @RequestBody CreateCampaignRequest request,
                                                  @AuthenticationPrincipal Jwt jwt) {
        UUID issuer = UUID.fromString(jwt.getSubject());
        UUID campaignId = campaigns.open(issuer, request.issuerProfile(), request.plan()).campaign().id();
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/api/v1/campaigns/" + campaignId))
                .body(CampaignDetails.of(queries.get(issuer, false, campaignId)));
    }

    @GetMapping("/api/v1/campaigns")
    @PreAuthorize("hasAnyRole('investor', 'issuer', 'verifier', 'admin')")
    public CampaignPage list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Size(max = 128) @Pattern(regexp = "^[A-Za-z0-9_-]+$") String cursor,
            @RequestParam(required = false) CampaignStatus status,
            @AuthenticationPrincipal Jwt jwt, Authentication authentication) {
        CampaignQueries.Page page = queries.list(UUID.fromString(jwt.getSubject()), isAdmin(authentication), status,
                cursor, limit);
        return new CampaignPage(page.items().stream().map(CampaignSummary::of).toList(), page.nextCursor());
    }

    @GetMapping("/api/v1/campaigns/{campaignId}")
    @PreAuthorize("hasAnyRole('investor', 'issuer', 'verifier', 'admin')")
    public CampaignDetails get(@PathVariable UUID campaignId, @AuthenticationPrincipal Jwt jwt,
                               Authentication authentication) {
        return CampaignDetails.of(queries.get(UUID.fromString(jwt.getSubject()), isAdmin(authentication),
                campaignId));
    }

    @PostMapping("/api/v1/campaigns/{campaignId}/transitions")
    @PreAuthorize("hasRole('admin')")
    public TransitionResponse transition(@PathVariable UUID campaignId, @Valid @RequestBody TransitionRequest request,
                                         @AuthenticationPrincipal Jwt jwt) {
        return TransitionResponse.of(campaigns.transition(campaignId, request.targetStatus(),
                UUID.fromString(jwt.getSubject()), request.reason()));
    }

    private static boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_admin".equals(authority.getAuthority()));
    }
}
