package chnu.edu.ledger.adapter.in.kafka;

import chnu.edu.ledger.application.SettlementService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class MatchingEventListener {

    static final Set<String> RELEASING_REJECTIONS = Set.of("INVALID_ORDER", "INVALID_QUANTITY", "INVALID_PRICE");

    private final SettlementService settlement;
    private final ObjectMapper objectMapper;

    public MatchingEventListener(SettlementService settlement, ObjectMapper objectMapper) {
        this.settlement = settlement;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(id = "ledger-settlement", idIsGroup = false, groupId = SettlementService.MATCHING_CONSUMER,
            topics = "${ledger.topics.matching-events}")
    public void onEvent(ConsumerRecord<String, String> record) throws IOException {
        JsonNode event = objectMapper.readTree(record.value());
        JsonNode payload = event.path("payload");
        switch (event.path("eventType").asText()) {
            case "TradeExecuted" -> settlement.settle(new SettlementService.TradeExecuted(
                    uuid(payload, "tradeId"), uuid(payload, "instrumentId"), uuid(payload, "buyOrderId"),
                    uuid(payload, "sellOrderId"), payload.path("priceMinor").asLong(),
                    payload.path("buyPriceMinor").asLong(payload.path("priceMinor").asLong()),
                    payload.path("quantity").asLong()));
            case "OrderCancelled" -> settlement.releaseOnEngineEvent(uuid(event, "eventId"),
                    uuid(payload, "orderId"));
            case "OrderRejected" -> {
                if (RELEASING_REJECTIONS.contains(payload.path("reason").asText())) {
                    settlement.releaseOnEngineEvent(uuid(event, "eventId"), uuid(payload, "orderId"));
                }
            }
            default -> {
            }
        }
    }

    private static UUID uuid(JsonNode node, String field) {
        return UUID.fromString(node.path(field).asText());
    }
}
