package chnu.edu.portfolio.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "portfolio")
public record PortfolioProperties(@NotNull Security security, @NotNull Scoring scoring) {

    public record Security(@NotBlank String issuer, @NotBlank String audience, String publicKeyLocation,
                           @NotBlank String jwkSetUri) {
    }

    public record Scoring(@NotBlank String baseUrl, @NotBlank String clientRegistration) {
    }
}
