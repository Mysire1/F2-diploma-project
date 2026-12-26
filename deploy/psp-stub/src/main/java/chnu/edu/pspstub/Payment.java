package chnu.edu.pspstub;

import java.time.Instant;
import java.util.UUID;

public record Payment(UUID paymentId, UUID orderRef, long amountMinor, PaymentStatus status, Instant createdAt,
                      Instant updatedAt, String traceparent) {

    Payment withStatus(PaymentStatus next, Instant now) {
        return new Payment(paymentId, orderRef, amountMinor, next, createdAt, now, traceparent);
    }
}
