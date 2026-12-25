package chnu.edu.distribution.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "distribution")
public record DistributionProperties(@NotNull Topics topics, @NotNull Security security, @NotNull Ledger ledger,
                                     @NotNull Psp psp) {

    public record Topics(@NotBlank String events, @NotBlank String campaignEvents) {
    }

    public record Security(@NotBlank String issuer, @NotBlank String audience, String publicKeyLocation,
                           @NotBlank String jwkSetUri) {
    }

    public record Ledger(@NotBlank String baseUrl, @NotBlank String clientRegistration) {
    }

    public record Psp(@NotBlank String baseUrl, @NotBlank String apiKey) {
    }
}
