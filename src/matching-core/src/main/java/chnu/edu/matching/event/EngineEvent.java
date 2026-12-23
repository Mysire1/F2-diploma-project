package chnu.edu.matching.event;

import java.util.UUID;

/**
 * Подія рушія зведення заявок. Події не містять випадкових значень і часу: однакова послідовність
 * команд породжує однакову послідовність подій, що є основою відновлення стану з журналу команд
 * (SRS-NFR-REL-04). Службові поля {@code eventId} і {@code occurredAt} додає сервіс під час публікації.
 */
public sealed interface EngineEvent permits OrderAccepted, TradeExecuted, OrderCancelled, OrderRejected {

    UUID instrumentId();
}
