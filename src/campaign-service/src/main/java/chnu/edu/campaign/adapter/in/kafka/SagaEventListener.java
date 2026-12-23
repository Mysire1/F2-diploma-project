package chnu.edu.campaign.adapter.in.kafka;

import chnu.edu.campaign.application.SagaEventHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Споживач подій Saga з топіка подій Ledger & Escrow Service. Повідомлення без потрібних полів або іншого
 * типу пропускаються; помилка обробки повертає запис на повторну доставку (offset не фіксується).
 */
@Component
public class SagaEventListener {

    private static final Set<String> SAGA_EVENTS = Set.of("InvestmentPaymentPending", "InvestmentConfirmed",
            "InvestmentFailed", "InvestmentRefunded");

    private final SagaEventHandler handler;
    private final ObjectMapper objectMapper;

    public SagaEventListener(SagaEventHandler handler, ObjectMapper objectMapper) {
        this.handler = handler;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(id = "campaign-saga", idIsGroup = false, groupId = SagaEventHandler.CONSUMER_GROUP,
            topics = "${campaign.topics.saga-events}")
    public void onEvent(ConsumerRecord<String, String> record) throws IOException {
        JsonNode event = objectMapper.readTree(record.value());
        String type = event.path("eventType").asText();
        if (!SAGA_EVENTS.contains(type) || !event.hasNonNull("eventId")
                || !event.path("payload").hasNonNull("investmentId")) {
            return;
        }
        JsonNode payload = event.path("payload");
        handler.handle(UUID.fromString(event.path("eventId").asText()), type,
                UUID.fromString(payload.path("investmentId").asText()),
                payload.hasNonNull("paymentUrl") ? payload.path("paymentUrl").asText() : null);
    }
}
