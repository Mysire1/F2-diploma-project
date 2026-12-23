package chnu.edu.matching.event;

import java.util.UUID;

/**
 * Угода між заявкою на купівлю та заявкою на продаж (UC-02, крок 6).
 *
 * <p>Ціна угоди — ціна заявки, що стояла в книзі (SRS-FUN-15). {@code tradeId} обчислюється
 * детерміновано з інструмента та порядкового номера, тому повторне відтворення журналу дає ті самі
 * ідентифікатори, і Ledger відкидає повторний розрахунок за {@code processed_messages}.
 */
public record TradeExecuted(
        UUID instrumentId,
        UUID tradeId,
        UUID buyOrderId,
        UUID sellOrderId,
        UUID buyerId,
        UUID sellerId,
        long priceMinor,
        long quantity,
        long sequence) implements EngineEvent {
}
