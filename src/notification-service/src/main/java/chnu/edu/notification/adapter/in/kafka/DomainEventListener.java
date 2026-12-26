package chnu.edu.notification.adapter.in.kafka;

import chnu.edu.notification.application.NotificationService;
import chnu.edu.notification.domain.Notification;
import chnu.edu.notification.domain.NotificationTemplates;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class DomainEventListener {

    private final NotificationService notifications;
    private final ObjectMapper objectMapper;

    public DomainEventListener(NotificationService notifications, ObjectMapper objectMapper) {
        this.notifications = notifications;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(id = "notification-events", idIsGroup = false, groupId = "notification-service",
            topics = {"${notification.topics.ledger-events}", "${notification.topics.distribution-events}"})
    public void onEvent(ConsumerRecord<String, String> record) throws IOException {
        JsonNode event = objectMapper.readTree(record.value());
        if (!event.hasNonNull("eventId")) {
            return;
        }
        UUID eventId = UUID.fromString(event.path("eventId").asString());
        JsonNode p = event.path("payload");
        List<Notification> messages = switch (event.path("eventType").asString()) {
            case "TrancheReleased" -> List.of(NotificationTemplates.trancheReleased(eventId, uuid(p, "issuerUserId"),
                    uuid(p, "campaignId"), p.path("amountMinor").asLong()));
            case "TradeSettled" -> NotificationTemplates.tradeSettled(eventId, uuid(p, "buyerId"), uuid(p, "sellerId"),
                    uuid(p, "instrumentId"), p.path("quantity").asLong(), p.path("priceMinor").asLong());
            case "PayoutPaid" -> List.of(NotificationTemplates.payoutPaid(eventId, uuid(p, "holderId"),
                    uuid(p, "campaignId"), p.path("amountMinor").asLong()));
            default -> List.of();
        };
        notifications.send(messages);
    }

    private static UUID uuid(JsonNode node, String field) {
        return UUID.fromString(node.path(field).asString());
    }
}
