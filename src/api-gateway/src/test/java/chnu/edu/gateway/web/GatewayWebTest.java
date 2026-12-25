package chnu.edu.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.ConnectException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class GatewayWebTest {

    @Test
    @DisplayName("SRS-NFR-REL-06: a refused connection maps to 503, a timeout to 504, anything else to 500")
    void mapsErrors() {
        assertThat(ProblemErrorHandler.status(new RuntimeException(new ConnectException("refused"))))
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(ProblemErrorHandler.status(new RuntimeException(new TimeoutException())))
                .isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(ProblemErrorHandler.status(new ResponseStatusException(HttpStatus.NOT_FOUND)))
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ProblemErrorHandler.status(new IllegalStateException("boom")))
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("SRS-FUN-20: only W3C traceparent values with non-zero ids are accepted")
    void validatesTraceparent() {
        assertThat(TraceparentFilter.valid("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")).isTrue();
        assertThat(TraceparentFilter.valid("00-" + "0".repeat(32) + "-00f067aa0ba902b7-01")).isFalse();
        assertThat(TraceparentFilter.valid("00-4bf92f3577b34da6a3ce929d0e0e4736-" + "0".repeat(16) + "-01")).isFalse();
        assertThat(TraceparentFilter.valid("ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")).isFalse();
        assertThat(TraceparentFilter.valid("garbage")).isFalse();
        assertThat(TraceparentFilter.valid(null)).isFalse();
    }

    @Test
    @DisplayName("SRS-FUN-20: internal paths are recognised regardless of case and repeated slashes")
    void recognisesInternalPaths() {
        assertThat(InternalPathFilter.isInternal("/internal/v1/reservations")).isTrue();
        assertThat(InternalPathFilter.isInternal("//Internal//v1")).isTrue();
        assertThat(InternalPathFilter.isInternal("/internal")).isTrue();
        assertThat(InternalPathFilter.isInternal("/internals")).isFalse();
        assertThat(InternalPathFilter.isInternal("/api/v1/internal")).isFalse();
    }

    @Test
    @DisplayName("2.4.8: 403 and 404 on identifier endpoints are counted per subject for the enumeration alert")
    void countsDenialsPerSubject() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        SecurityDenialMetrics metrics = new SecurityDenialMetrics(registry);

        metrics.count(HttpStatus.NOT_FOUND, "alice");
        metrics.count(HttpStatus.FORBIDDEN, "alice");
        metrics.count(HttpStatus.OK, "alice");
        metrics.count(HttpStatus.NOT_FOUND, "bob");

        assertThat(registry.get(SecurityDenialMetrics.METRIC).tag("sub", "alice").counter().count()).isEqualTo(2.0);
        assertThat(registry.get(SecurityDenialMetrics.METRIC).tag("sub", "bob").counter().count()).isEqualTo(1.0);
    }
}
