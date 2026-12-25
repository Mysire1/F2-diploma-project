package chnu.edu.notification.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "notification")
public record NotificationProperties(@NotNull Topics topics, @NotBlank String from, @NotNull @Valid Directory directory,
                                     @Min(1) int deduplicationCapacity) {

    public record Topics(@NotBlank String ledgerEvents, @NotBlank String distributionEvents) {
    }

    public enum DirectoryType {
        KEYCLOAK, TEMPLATE
    }

    public record Directory(@NotNull DirectoryType type, String recipientTemplate, String adminRealmUrl,
                            String tokenUri, String clientId, String clientSecret) {
    }
}
