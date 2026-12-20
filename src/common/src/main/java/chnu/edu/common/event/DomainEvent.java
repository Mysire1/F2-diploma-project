package chnu.edu.common.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Базовий контракт доменної події, що публікується через Transactional Outbox у Kafka.
 *
 * <p>{@code eventId} (UUIDv7) — ключ Idempotent Consumer у таблиці {@code processed_messages}
 * (SRS-NFR-REL-02); {@code schemaVersion} перевіряється споживачем, і подія з невідомою версією
 * переноситься в топік {@code *.dlq} (2.4.4). Конкретні події — Java records, що реалізують цей інтерфейс.
 */
public interface DomainEvent {

    UUID eventId();

    Instant occurredAt();

    int schemaVersion();

    /** Тип події для поля {@code event_type} outbox; за замовчуванням — проста назва класу. */
    default String eventType() {
        return getClass().getSimpleName();
    }
}
