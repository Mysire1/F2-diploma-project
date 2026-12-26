package chnu.edu.pspstub;

import chnu.edu.observability.OutboxTracing;
import org.springframework.beans.factory.ObjectProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PaymentApiController {

    private final PaymentStore payments;
    private final ObjectProvider<OutboxTracing> tracing;
    private final Faults faults;
    private final PspProperties properties;

    PaymentApiController(PaymentStore payments, Faults faults, PspProperties properties,
                         ObjectProvider<OutboxTracing> tracing) {
        this.tracing = tracing;
        this.payments = payments;
        this.faults = faults;
        this.properties = properties;
    }

    record CreatePaymentRequest(@NotNull UUID orderRef, @Min(1) long amountMinor) {
    }

    record PaymentResponse(UUID paymentId, UUID orderRef, long amountMinor, PaymentStatus status, String paymentUrl) {
    }

    @PostMapping("/payments")
    ResponseEntity<?> create(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
                             @Valid @RequestBody CreatePaymentRequest request) throws InterruptedException {
        if (!authorized(apiKey)) {
            return unauthorized();
        }
        Duration delay = faults.createDelay();
        if (!delay.isZero()) {
            Thread.sleep(delay);
        }
        if (faults.createFailure()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "unavailable"));
        }
        PaymentStore.Created created = payments.create(request.orderRef(), request.amountMinor(), currentTraceparent());
        Payment payment = created.payment();
        if (payment.amountMinor() != request.amountMinor()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "amount-mismatch"));
        }
        return ResponseEntity.status(created.fresh() ? HttpStatus.CREATED : HttpStatus.OK).body(response(payment));
    }

    @GetMapping("/payments/{orderRef}")
    ResponseEntity<?> get(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
                          @PathVariable UUID orderRef) {
        if (!authorized(apiKey)) {
            return unauthorized();
        }
        return payments.byOrderRef(orderRef)
                .<ResponseEntity<?>>map(payment -> ResponseEntity.ok(response(payment)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/payments/{orderRef}/cancel")
    ResponseEntity<?> cancel(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
                             @PathVariable UUID orderRef) {
        if (!authorized(apiKey)) {
            return unauthorized();
        }
        Payment payment = payments.byOrderRef(orderRef).orElse(null);
        if (payment == null) {
            return ResponseEntity.notFound().build();
        }
        if (faults.ignoreCancel()) {
            return ResponseEntity.ok(response(payment));
        }
        Payment cancelled = payments.transition(payment, PaymentStatus.PENDING, PaymentStatus.CANCELLED);
        if (cancelled.status() != PaymentStatus.CANCELLED) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(response(cancelled));
        }
        return ResponseEntity.ok(response(cancelled));
    }

    @PostMapping("/payments/{orderRef}/refund")
    ResponseEntity<?> refund(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
                             @PathVariable UUID orderRef) {
        if (!authorized(apiKey)) {
            return unauthorized();
        }
        Payment payment = payments.byOrderRef(orderRef).orElse(null);
        if (payment == null) {
            return ResponseEntity.notFound().build();
        }
        Payment refunded = payments.transition(payment, PaymentStatus.SUCCEEDED, PaymentStatus.REFUNDED);
        if (refunded.status() != PaymentStatus.REFUNDED) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(response(refunded));
        }
        return ResponseEntity.ok(response(refunded));
    }

    private PaymentResponse response(Payment payment) {
        return new PaymentResponse(payment.paymentId(), payment.orderRef(), payment.amountMinor(), payment.status(),
                properties.publicUrl() + "/pay/" + payment.paymentId());
    }

    private boolean authorized(String apiKey) {
        return apiKey != null && MessageDigest.isEqual(apiKey.getBytes(StandardCharsets.UTF_8),
                properties.apiKey().getBytes(StandardCharsets.UTF_8));
    }

    private static ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "unauthorized"));
    }

    private String currentTraceparent() {
        OutboxTracing outboxTracing = tracing.getIfAvailable();
        return outboxTracing == null ? null : outboxTracing.currentTraceparent();
    }
}
