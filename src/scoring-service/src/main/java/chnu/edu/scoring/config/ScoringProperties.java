package chnu.edu.scoring.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "scoring")
public record ScoringProperties(@NotNull Topics topics, @NotNull Security security, @NotNull RiskData riskData,
                                @NotNull Simulation simulation, @NotNull Duration cacheTtl) {

    public record Topics(@NotBlank String campaignEvents) {
    }

    public record Security(@NotBlank String issuer, @NotBlank String audience, String publicKeyLocation,
                           @NotBlank String jwkSetUri) {
    }

    public record RiskData(@NotBlank String fixtures, @NotNull Duration timeout, @NotNull Duration latency) {
    }

    public record Simulation(@Min(0) int volumeVolatilityBp, @Min(0) int priceVolatilityBp,
                             @Min(0) int maxDefaultProbabilityBp, @Min(0) int recoveryRateBp,
                             @Min(1) int scenarios) {
    }
}
