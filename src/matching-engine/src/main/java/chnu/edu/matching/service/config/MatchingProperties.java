package chnu.edu.matching.service.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Налаштування рушія ({@code matching.*} в {@code application.yml}). */
@Validated
@ConfigurationProperties(prefix = "matching")
public record MatchingProperties(
        @NotNull Topics topics,
        @NotNull Snapshot snapshot,
        @NotNull Duration deduplicationWindow,
        @NotNull Release release,
        @NotNull Ledger ledger,
        @NotNull Api api,
        @NotNull Security security) {

    public record Topics(
            @NotBlank String commands,
            @NotBlank String commandsDlq,
            @NotBlank String events,
            @Min(1) int partitions,
            @Min(1) short replicationFactor) {
    }

    /** Знімок робиться кожні {@code everyCommands} команд розділу або раз на {@code interval}. */
    public record Snapshot(@Min(1) int everyCommands, @NotNull Duration interval, @Min(1) int keep) {
    }

    /** Група споживачів, що звільняє резерви за подіями скасування. */
    public record Release(@NotBlank String groupId) {
    }

    /** Ledger & Escrow Service: адреса, базова затримка повторів компенсації, реєстрація OAuth2-клієнта. */
    public record Ledger(@NotBlank String baseUrl, @NotNull Duration retryBaseDelay, @NotBlank String clientRegistration) {
    }

    /** Синхронний API: тайм-аут очікування скасування і значення {@code Retry-After} для 503. */
    public record Api(@NotNull Duration cancelTimeout, @Min(1) int retryAfterSeconds) {
    }

    /**
     * Перевірка JWT (SRS-NFR-SEC-01): видавець, аудиторія, ключі JWKS або — для локального запуску й тестів —
     * публічний ключ RSA у форматі PEM; дозволений origin для WebSocket.
     */
    public record Security(@NotBlank String issuer, @NotBlank String audience, String publicKeyLocation,
                           @NotBlank String allowedOrigin) {
    }
}
