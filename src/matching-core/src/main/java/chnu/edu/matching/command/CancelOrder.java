package chnu.edu.matching.command;

import java.util.UUID;

/** Скасування залишку активної заявки її власником (SRS-FUN-16). */
public record CancelOrder(UUID orderId, UUID ownerId) implements EngineCommand {
}
