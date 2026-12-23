package chnu.edu.campaign.application.port;

import java.util.Map;
import java.util.UUID;

/** Вихідний порт: запис доменної події в {@code campaign_outbox} у поточній транзакції (Transactional Outbox). */
public interface EventPublisher {

    void publish(String aggregateType, UUID aggregateId, String eventType, Map<String, Object> payload);
}
