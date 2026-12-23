package chnu.edu.campaign.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Налаштування Campaign Service ({@code campaign.*}). */
@Validated
@ConfigurationProperties(prefix = "campaign")
public record CampaignProperties(@NotNull Topics topics, @NotNull Security security) {

    /** {@code events} — власні події (Outbox), {@code sagaEvents} — події Saga від Ledger & Escrow Service. */
    public record Topics(@NotBlank String events, @NotBlank String sagaEvents) {
    }

    public record Security(@NotBlank String issuer, @NotBlank String audience, String publicKeyLocation) {
    }
}
