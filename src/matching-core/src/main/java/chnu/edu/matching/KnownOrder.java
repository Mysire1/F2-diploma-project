package chnu.edu.matching;

import java.time.Instant;
import java.util.UUID;

/**
 * Прийнятий {@code orderId} з власником і часом подання. Використовується для відхилення повторних
 * заявок і для відповіді 404 на скасування чужої заявки; зберігається в знімку (таблиця
 * {@code snapshot_known_orders}, IM-11).
 */
public record KnownOrder(UUID orderId, UUID ownerId, Instant submittedAt) {
}
