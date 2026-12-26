package chnu.edu.ledger.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "ledger")
public record LedgerProperties(@NotNull Topics topics, @NotNull Security security, @NotNull Payment payment,
                               @NotNull Saga saga) {

    public record Topics(@NotBlank String events, @NotBlank String campaignEvents,
                         @NotBlank String matchingEvents) {
    }

    public record Security(@NotBlank String issuer, @NotBlank String audience, String publicKeyLocation,
                           @NotBlank String jwkSetUri) {
    }

    public record Payment(@NotBlank String baseUrl, @NotBlank String apiKey, @NotBlank String webhookSecret,
                          @NotNull Duration webhookTolerance) {
    }

    public record Saga(@NotNull Duration paymentDeadline) {
    }
}
