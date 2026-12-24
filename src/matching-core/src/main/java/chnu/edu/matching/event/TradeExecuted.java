package chnu.edu.matching.event;

import java.util.UUID;

public record TradeExecuted(
        UUID instrumentId,
        UUID tradeId,
        UUID buyOrderId,
        UUID sellOrderId,
        UUID buyerId,
        UUID sellerId,
        long priceMinor,
        long buyPriceMinor,
        long quantity,
        long sequence) implements EngineEvent {
}
