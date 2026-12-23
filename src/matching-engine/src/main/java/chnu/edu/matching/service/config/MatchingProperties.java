package chnu.edu.matching.service.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "matching")
public record MatchingProperties(
        @NotNull Topics topics,
        @NotNull Snapshot snapshot,
        @NotNull Duration deduplicationWindow) {

    public record Topics(
            @NotBlank String commands,
            @NotBlank String commandsDlq,
            @NotBlank String events,
            @Min(1) int partitions,
            @Min(1) short replicationFactor) {
    }

    public record Snapshot(@Min(1) int everyCommands, @NotNull Duration interval, @Min(1) int keep) {
    }
}
