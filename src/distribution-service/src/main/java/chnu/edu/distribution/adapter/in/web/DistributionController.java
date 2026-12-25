package chnu.edu.distribution.adapter.in.web;

import chnu.edu.distribution.application.DistributionService;
import chnu.edu.distribution.application.port.DistributionRepository;
import chnu.edu.distribution.domain.Distribution;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DistributionController {

    private final DistributionService distributions;

    public DistributionController(DistributionService distributions) {
        this.distributions = distributions;
    }

    record CreateDistributionRequest(@NotNull @Min(0) @Max(100_000_000_000L) Long amountMinor,
                                     @NotNull LocalDate recordDate) {
    }

    record DistributionResponse(UUID id, UUID campaignId, long amountMinor, LocalDate recordDate, String status,
                                long totalShares, int holders, long paidMinor, Instant createdAt) {

        static DistributionResponse of(Distribution d, int holders, long paid) {
            return new DistributionResponse(d.id(), d.campaignId(), d.totalAmountMinor(), d.recordDate(),
                    d.status().name(), d.totalShares(), holders, paid, d.createdAt());
        }
    }

    @PostMapping("/api/v1/campaigns/{campaignId}/distributions")
    @PreAuthorize("hasAnyRole('issuer', 'admin')")
    ResponseEntity<DistributionResponse> create(@PathVariable UUID campaignId,
                                                @RequestHeader("Idempotency-Key")
                                                @Pattern(regexp = "^[A-Za-z0-9_-]{16,64}$") String key,
                                                @Valid @RequestBody CreateDistributionRequest request,
                                                Authentication authentication) {
        DistributionService.Created created = distributions.create(subject(authentication), admin(authentication),
                new DistributionService.Request(campaignId, request.amountMinor(), request.recordDate(), key));
        DistributionResponse body = DistributionResponse.of(created.distribution(), 0, 0);
        return ResponseEntity.accepted().location(URI.create("/api/v1/distributions/" + body.id())).body(body);
    }

    @GetMapping("/api/v1/distributions/{distributionId}")
    @PreAuthorize("hasAnyRole('issuer', 'admin')")
    DistributionResponse get(@PathVariable UUID distributionId, Authentication authentication) {
        DistributionRepository.Summary summary = distributions.get(distributionId, subject(authentication),
                admin(authentication));
        return DistributionResponse.of(summary.distribution(), summary.holders(), summary.paidMinor());
    }

    private static UUID subject(Authentication authentication) {
        return UUID.fromString(((Jwt) authentication.getPrincipal()).getSubject());
    }

    private static boolean admin(Authentication authentication) {
        return authentication.getAuthorities().stream().anyMatch(a -> "ROLE_admin".equals(a.getAuthority()));
    }
}
