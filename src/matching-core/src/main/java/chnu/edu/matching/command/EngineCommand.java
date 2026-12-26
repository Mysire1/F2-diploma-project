package chnu.edu.matching.command;

import java.util.UUID;

public sealed interface EngineCommand permits PlaceOrder, CancelOrder {

    UUID orderId();

    UUID ownerId();
}
