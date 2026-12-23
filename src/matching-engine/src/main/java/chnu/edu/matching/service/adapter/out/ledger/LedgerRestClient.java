package chnu.edu.matching.service.adapter.out.ledger;

import chnu.edu.matching.Side;
import chnu.edu.matching.service.application.order.DependencyUnavailableException;
import chnu.edu.matching.service.application.order.InsufficientFundsException;
import chnu.edu.matching.service.application.port.LedgerReservations;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Клієнт внутрішнього API Ledger & Escrow Service ({@code API-INT-01}, {@code API-INT-02}): тайм-аут 2 с,
 * Circuit Breaker Resilience4j (SRS-NFR-REL-06), компенсаційне звільнення резерву з повторами (EF-02A).
 */
public class LedgerRestClient implements LedgerReservations, AutoCloseable {

    static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final Logger log = LoggerFactory.getLogger(LedgerRestClient.class);
    private static final int MAX_RELEASE_ATTEMPTS = 8;

    private final RestClient http;
    private final ServiceTokenProvider tokens;
    private final CircuitBreaker circuitBreaker;
    private final ScheduledExecutorService retries = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("ledger-release-retry").daemon().factory());
    private final Duration retryBaseDelay;

    public LedgerRestClient(String baseUrl, ServiceTokenProvider tokens, CircuitBreaker circuitBreaker,
                            Duration retryBaseDelay) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build());
        factory.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.tokens = tokens;
        this.circuitBreaker = circuitBreaker;
        this.retryBaseDelay = retryBaseDelay;
    }

    record CreateReservationRequest(UUID orderId, UUID ownerId, UUID instrumentId, Side side, long amount) {
    }

    @Override
    public void reserve(UUID orderId, UUID ownerId, UUID instrumentId, Side side, long amount) {
        call(() -> http.post()
                .uri("/internal/v1/reservations")
                .contentType(MediaType.APPLICATION_JSON)
                .headers(h -> h.setBearerAuth(tokens.token()))
                .body(new CreateReservationRequest(orderId, ownerId, instrumentId, side, amount))
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public void release(UUID orderId) {
        call(() -> {
            try {
                http.delete()
                        .uri("/internal/v1/reservations/{orderId}", orderId)
                        .headers(h -> h.setBearerAuth(tokens.token()))
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException.NotFound e) {
                log.debug("Reservation {} not found, treated as released", orderId);
            }
            return null;
        });
    }

    @Override
    public void releaseEventually(UUID orderId) {
        scheduleRelease(orderId, 1, Duration.ZERO);
    }

    private void scheduleRelease(UUID orderId, int attempt, Duration delay) {
        retries.schedule(() -> {
            try {
                release(orderId);
            } catch (RuntimeException e) {
                if (attempt >= MAX_RELEASE_ATTEMPTS) {
                    log.error("Compensating release of reservation {} failed after {} attempts", orderId, attempt);
                    return;
                }
                scheduleRelease(orderId, attempt + 1, retryBaseDelay.multipliedBy(1L << Math.min(attempt, 10)));
            }
        }, delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void call(Supplier<?> request) {
        try {
            circuitBreaker.executeSupplier(request);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().isSameCodeAs(HttpStatus.UNPROCESSABLE_ENTITY)) {
                throw new InsufficientFundsException("Insufficient funds or shares for the reservation");
            }
            throw new IllegalStateException("Ledger rejected the request with " + e.getStatusCode(), e);
        } catch (CallNotPermittedException e) {
            throw new DependencyUnavailableException("Ledger circuit breaker is open", false, e);
        } catch (ResourceAccessException | HttpServerErrorException e) {
            throw new DependencyUnavailableException("Ledger is unavailable", true, e);
        }
    }

    @Override
    public void close() {
        retries.shutdownNow();
    }
}
