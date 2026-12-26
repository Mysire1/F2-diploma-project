package chnu.edu.pspstub;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PayoutController {

    private final Map<String, Payout> payouts = new ConcurrentHashMap<>();
    private final Faults faults;
    private final PspProperties properties;
    private final Clock clock;

    PayoutController(Faults faults, PspProperties properties, Clock clock) {
        this.faults = faults;
        this.properties = properties;
        this.clock = clock;
    }

    record PayoutRequest(@NotBlank @Size(max = 128) String payoutRef, @NotNull UUID beneficiaryId,
                         @Min(1) long amountMinor) {
    }

    record Payout(UUID payoutId, String payoutRef, UUID beneficiaryId, long amountMinor, String status,
                  Instant paidAt) {
    }

    @PostMapping("/payouts")
    ResponseEntity<?> pay(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
                          @Valid @RequestBody PayoutRequest request) {
        if (!authorized(apiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "unauthorized"));
        }
        if (faults.createFailure()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "unavailable"));
        }
        Payout candidate = new Payout(UUID.randomUUID(), request.payoutRef(), request.beneficiaryId(),
                request.amountMinor(), "PAID", clock.instant());
        Payout stored = payouts.putIfAbsent(request.payoutRef(), candidate);
        if (stored == null) {
            return ResponseEntity.status(HttpStatus.CREATED).body(candidate);
        }
        if (stored.amountMinor() != request.amountMinor() || !stored.beneficiaryId().equals(request.beneficiaryId())) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "payout-mismatch"));
        }
        return ResponseEntity.ok(stored);
    }

    @GetMapping("/payouts/{payoutRef}")
    ResponseEntity<?> get(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
                          @PathVariable String payoutRef) {
        if (!authorized(apiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "unauthorized"));
        }
        Payout payout = payouts.get(payoutRef);
        return payout == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(payout);
    }

    private boolean authorized(String apiKey) {
        return apiKey != null && MessageDigest.isEqual(apiKey.getBytes(StandardCharsets.UTF_8),
                properties.apiKey().getBytes(StandardCharsets.UTF_8));
    }
}
