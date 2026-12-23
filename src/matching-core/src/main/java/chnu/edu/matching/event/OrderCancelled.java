package chnu.edu.matching.event;

import java.util.UUID;

/**
 * Залишок заявки скасовано; резерв на {@code cancelledQuantity} підлягає звільненню (SRS-FUN-16).
 */
public record OrderCancelled(
        UUID instrumentId,
        UUID orderId,
        UUID ownerId,
        long cancelledQuantity,
        Reason reason) implements EngineEvent {

    public enum Reason {
        /** Скасування власником (команда {@code CancelOrder}). */
        OWNER_REQUEST,
        /** Ринкова заявка без достатньої ліквідності (2.6.4, крок 5). */
        NO_LIQUIDITY,
        /** Вхідна заявка натрапила на заявку того самого власника (Self-Trade Prevention, IM-10). */
        SELF_TRADE_PREVENTION
    }
}
