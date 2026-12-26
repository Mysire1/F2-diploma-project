package chnu.edu.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(classes = ObservabilityTest.App.class, properties = "management.tracing.sampling.probability=1.0")
class ObservabilityTest {

    @SpringBootApplication
    static class App {
    }

    @Autowired
    private Tracer tracer;

    @Autowired
    private OutboxTracing tracing;

    @Test
    @DisplayName("SRS-NFR-OBS-01: an outbox event keeps the trace of the request that produced it")
    void continuesTheStoredTrace() {
        Span request = tracer.nextSpan().name("request").start();
        String stored;
        try (var scope = tracer.withSpan(request)) {
            stored = tracing.currentTraceparent();
        } finally {
            request.end();
        }
        AtomicReference<String> published = new AtomicReference<>();

        tracing.inSpan(stored, "outbox publish", () -> {
            published.set(tracer.currentSpan().context().traceId());
            return null;
        });

        assertThat(stored).matches("00-" + request.context().traceId() + "-[0-9a-f]{16}-[0-9a-f]{2}");
        assertThat(published.get()).isEqualTo(request.context().traceId());
    }

    @Test
    @DisplayName("SRS-NFR-OBS-01: an event without a stored trace starts a new one")
    void startsANewTraceWithoutParent() {
        assertThat(tracing.currentTraceparent()).isNull();
        AtomicReference<String> traceId = new AtomicReference<>();

        tracing.inSpan(null, "outbox publish", () -> {
            traceId.set(tracer.currentSpan().context().traceId());
            return null;
        });

        assertThat(traceId.get()).matches("[0-9a-f]{32}");
        assertThat(tracer.currentSpan()).isNull();
    }

    @Test
    @DisplayName("SRS-NFR-OBS-02: the outbox backlog gauge counts unpublished events")
    void measuresTheOutboxBacklog() {
        JdbcTemplate jdbc = new JdbcTemplate() {
            @Override
            public <T> T queryForObject(String sql, Class<T> requiredType) {
                assertThat(sql).isEqualTo("SELECT count(*) FROM ledger_outbox WHERE published_at IS NULL");
                return requiredType.cast(7L);
            }
        };
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        OutboxBacklogMetrics.register(registry, jdbc, "ledger_outbox");

        assertThat(registry.get(OutboxBacklogMetrics.METRIC).tag("table", "ledger_outbox").gauge().value())
                .isEqualTo(7.0);
        assertThatThrownBy(() -> OutboxBacklogMetrics.register(registry, jdbc, "ledger_outbox; DROP TABLE x"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
