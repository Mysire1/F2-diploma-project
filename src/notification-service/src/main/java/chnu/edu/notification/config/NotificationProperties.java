package chnu.edu.notification.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "notification")
public record NotificationProperties(@NotNull Topics topics, @NotBlank String from, @NotBlank String recipientTemplate,
                                     @Min(1) int deduplicationCapacity) {

    public record Topics(@NotBlank String ledgerEvents, @NotBlank String distributionEvents) {
    }
}
