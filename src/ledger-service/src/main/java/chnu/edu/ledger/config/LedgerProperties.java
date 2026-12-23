package chnu.edu.ledger.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "ledger")
public record LedgerProperties(@NotNull Topics topics, @NotNull Security security) {

    public record Topics(@NotBlank String events) {
    }

    public record Security(@NotBlank String issuer, @NotBlank String audience, String publicKeyLocation) {
    }
}
