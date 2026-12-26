package chnu.edu.pspstub;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "psp")
public record PspProperties(@NotBlank String publicUrl, @NotBlank String apiKey, @NotNull Webhook webhook,
                            @NotNull FaultSettings faults) {

    public record Webhook(@NotBlank String url, @NotBlank String secret, @Min(1) int maxAttempts,
                          @NotNull Duration initialDelay, @NotNull Duration maxDelay) {
    }

    public record FaultSettings(@NotNull Duration createDelay, boolean createFailure, boolean dropWebhooks,
                                boolean ignoreCancel) {
    }
}
