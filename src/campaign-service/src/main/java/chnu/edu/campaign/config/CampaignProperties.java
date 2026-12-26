package chnu.edu.campaign.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "campaign")
public record CampaignProperties(@NotNull Topics topics, @NotNull Security security) {

    public record Topics(@NotBlank String events, @NotBlank String sagaEvents) {
    }

    public record Security(@NotBlank String issuer, @NotBlank String audience, String publicKeyLocation,
                           @NotBlank String jwkSetUri) {
    }
}
