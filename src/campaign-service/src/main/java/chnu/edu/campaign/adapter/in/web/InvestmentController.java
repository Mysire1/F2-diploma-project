package chnu.edu.campaign.adapter.in.web;

import chnu.edu.campaign.adapter.in.web.Responses.InvestmentPageResponse;
import chnu.edu.campaign.adapter.in.web.Responses.InvestmentResponse;
import chnu.edu.campaign.application.InvestmentQueries;
import chnu.edu.campaign.application.InvestmentService;
import chnu.edu.campaign.domain.InvestmentStatus;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code createInvestment} (API-REQ-01), {@code listMyInvestments} (API-REQ-02), {@code getInvestment} (API-REQ-03). */
@RestController
public class InvestmentController {

    private final InvestmentService investments;
    private final InvestmentQueries queries;

    public InvestmentController(InvestmentService investments, InvestmentQueries queries) {
        this.investments = investments;
        this.queries = queries;
    }

    @PostMapping("/api/v1/campaigns/{campaignId}/investments")
    @PreAuthorize("hasRole('investor')")
    public ResponseEntity<InvestmentResponse> invest(
            @PathVariable UUID campaignId,
            @RequestHeader("Idempotency-Key") @Size(min = 16, max = 64) @Pattern(regexp = "^[A-Za-z0-9_-]+$")
            String idempotencyKey,
            @Valid @RequestBody CreateInvestmentRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        InvestmentService.InvestResult result = investments.invest(UUID.fromString(jwt.getSubject()), campaignId,
                idempotencyKey, request.amountMinor());
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/api/v1/investments/" + result.investment().id()))
                .body(InvestmentResponse.of(result.investment()));
    }

    @GetMapping("/api/v1/investments")
    @PreAuthorize("hasRole('investor')")
    public InvestmentPageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Size(max = 128) @Pattern(regexp = "^[A-Za-z0-9_-]+$") String cursor,
            @RequestParam(required = false) InvestmentStatus status,
            @AuthenticationPrincipal Jwt jwt) {
        InvestmentQueries.Page page = queries.list(UUID.fromString(jwt.getSubject()), status, cursor, limit);
        return new InvestmentPageResponse(page.items().stream().map(InvestmentResponse::of).toList(),
                page.nextCursor());
    }

    @GetMapping("/api/v1/investments/{investmentId}")
    @PreAuthorize("hasAnyRole('investor', 'admin')")
    public InvestmentResponse get(@PathVariable UUID investmentId, @AuthenticationPrincipal Jwt jwt,
                                  Authentication authentication) {
        boolean admin = authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_admin".equals(authority.getAuthority()));
        return InvestmentResponse.of(queries.get(UUID.fromString(jwt.getSubject()), admin, investmentId));
    }
}
