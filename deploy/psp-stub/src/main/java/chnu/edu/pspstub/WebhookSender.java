package chnu.edu.pspstub;

import chnu.edu.observability.OutboxTracing;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

@Component
public class WebhookSender implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(WebhookSender.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final PspProperties.Webhook settings;
    private final Faults faults;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("webhook-sender").daemon().factory());

    WebhookSender(PspProperties properties, Faults faults, ObjectMapper objectMapper, Clock clock) {
        this.settings = properties.webhook();
        this.faults = faults;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public UUID send(Payment payment) {
        Map<String, Object> event = new LinkedHashMap<>();
        UUID eventId = UUID.randomUUID();
        event.put("eventId", eventId);
        event.put("paymentId", payment.paymentId().toString());
        event.put("investmentId", payment.orderRef());
        event.put("status", payment.status().name());
        event.put("amountMinor", payment.amountMinor());
        event.put("occurredAt", payment.updatedAt());
        String body;
        try {
            body = objectMapper.writeValueAsString(event);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
        if (faults.dropWebhooks()) {
            log.info("Webhook {} for payment {} dropped by fault mode", eventId, payment.paymentId());
            return eventId;
        }
        schedule(eventId, body, payment.traceparent(), 1, Duration.ZERO);
        return eventId;
    }

    private void schedule(UUID eventId, String body, String traceparent, int attempt, Duration delay) {
        scheduler.schedule(() -> deliver(eventId, body, traceparent, attempt), delay.toMillis(),
                TimeUnit.MILLISECONDS);
    }

    private void deliver(UUID eventId, String body, String traceparent, int attempt) {
        long timestamp = clock.instant().getEpochSecond();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(settings.url()))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .header("X-Timestamp", Long.toString(timestamp))
                .header("X-Signature", WebhookSigner.sign(settings.secret(), timestamp, body))
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (traceparent != null) {
            builder.header(OutboxTracing.HEADER, traceparent);
        }
        HttpRequest request = builder.build();
        int status;
        try {
            status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException e) {
            status = -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (status >= 200 && status < 300) {
            log.info("Webhook {} delivered on attempt {}", eventId, attempt);
            return;
        }
        if (attempt >= settings.maxAttempts()) {
            log.warn("Webhook {} abandoned after {} attempts, last status {}", eventId, attempt, status);
            return;
        }
        Duration next = settings.initialDelay().multipliedBy(1L << Math.min(attempt - 1, 16));
        if (next.compareTo(settings.maxDelay()) > 0) {
            next = settings.maxDelay();
        }
        log.info("Webhook {} attempt {} failed with status {}, retry in {}", eventId, attempt, status, next);
        schedule(eventId, body, traceparent, attempt + 1, next);
    }

    @Override
    public void destroy() {
        scheduler.shutdownNow();
    }
}
