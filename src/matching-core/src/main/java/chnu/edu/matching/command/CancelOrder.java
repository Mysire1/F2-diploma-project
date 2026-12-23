package chnu.edu.matching.command;

import java.util.UUID;

public record CancelOrder(UUID orderId, UUID ownerId) implements EngineCommand {
}
