package chnu.edu.matching.command;

import java.util.UUID;

/** Команда журналу {@code orders.commands}, що змінює стан книги заявок одного інструмента. */
public sealed interface EngineCommand permits PlaceOrder, CancelOrder {

    UUID orderId();

    UUID ownerId();
}
