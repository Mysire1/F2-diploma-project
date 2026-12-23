package chnu.edu.distribution.domain;

import java.util.UUID;

public record Payout(UUID holderId, long amountMinor, long remainderNumerator, String idempotencyKey) {
}
