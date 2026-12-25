package chnu.edu.matching;

import java.time.Instant;
import java.util.UUID;

public record KnownOrder(UUID orderId, UUID ownerId, Instant submittedAt) {
}
