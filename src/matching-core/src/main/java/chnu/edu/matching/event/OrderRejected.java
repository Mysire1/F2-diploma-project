package chnu.edu.matching.event;

import java.util.UUID;

/** Команду відхилено без зміни стану книги. */
public record OrderRejected(
        UUID instrumentId,
        UUID orderId,
        UUID ownerId,
        Reason reason) implements EngineEvent {

    public enum Reason {
        /** Порожні обов'язкові поля команди. */
        INVALID_ORDER,
        /** {@code q ≤ 0} (2.6.4, крок 1). */
        INVALID_QUANTITY,
        /** Лімітна заявка з {@code p ≤ 0} (2.6.4, крок 1). */
        INVALID_PRICE,
        /** Заявку з таким {@code orderId} уже прийнято раніше. */
        DUPLICATE_ORDER_ID,
        /** Скасування невідомої або чужої заявки; сервіс повертає 404. */
        ORDER_NOT_FOUND,
        /** Скасування заявки, яку вже виконано або скасовано; сервіс повертає 409. */
        ORDER_NOT_ACTIVE
    }
}
