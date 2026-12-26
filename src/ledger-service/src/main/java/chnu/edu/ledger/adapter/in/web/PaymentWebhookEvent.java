package chnu.edu.ledger.adapter.in.web;

import java.time.OffsetDateTime;
import java.util.UUID;

record PaymentWebhookEvent(UUID eventId, String paymentId, UUID investmentId, Status status, Long amountMinor,
                           OffsetDateTime occurredAt) {

    enum Status {
        SUCCEEDED,
        FAILED
    }

    boolean complete() {
        return eventId != null && paymentId != null && !paymentId.isBlank() && paymentId.length() <= 64
                && investmentId != null && status != null && amountMinor != null && amountMinor >= 1
                && occurredAt != null;
    }
}
