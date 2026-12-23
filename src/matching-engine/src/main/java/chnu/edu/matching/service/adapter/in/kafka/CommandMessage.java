package chnu.edu.matching.service.adapter.in.kafka;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.command.PlaceOrder;
import java.time.Instant;
import java.util.UUID;

/**
 * Формат повідомлення топіка {@code orders.commands} (JSON, ключ — {@code instrumentId}).
 * Для {@code CANCEL} поля заявки відсутні.
 */
public record CommandMessage(
        int schemaVersion,
        Type type,
        UUID orderId,
        UUID ownerId,
        Side side,
        OrderType orderType,
        Long priceMinor,
        Long quantity,
        Instant submittedAt) {

    public static final int SCHEMA_VERSION = 1;

    public enum Type { PLACE, CANCEL }

    public static CommandMessage of(EngineCommand command) {
        return switch (command) {
            case PlaceOrder p -> new CommandMessage(SCHEMA_VERSION, Type.PLACE, p.orderId(), p.ownerId(), p.side(),
                    p.type(), p.type() == OrderType.LIMIT ? p.priceMinor() : null, p.quantity(), p.submittedAt());
            case CancelOrder c -> new CommandMessage(SCHEMA_VERSION, Type.CANCEL, c.orderId(), c.ownerId(),
                    null, null, null, null, null);
        };
    }

    /** Перетворює повідомлення на команду ядра; кидає {@link IllegalArgumentException} для некоректної схеми. */
    public EngineCommand toCommand() {
        if (schemaVersion != SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported command schemaVersion " + schemaVersion);
        }
        if (type == null || orderId == null || ownerId == null) {
            throw new IllegalArgumentException("Command type, orderId and ownerId are required");
        }
        return switch (type) {
            case PLACE -> {
                if (side == null || orderType == null || quantity == null || submittedAt == null) {
                    throw new IllegalArgumentException("PLACE requires side, orderType, quantity and submittedAt");
                }
                yield new PlaceOrder(orderId, ownerId, side, orderType, priceMinor == null ? 0 : priceMinor,
                        quantity, submittedAt);
            }
            case CANCEL -> new CancelOrder(orderId, ownerId);
        };
    }
}
