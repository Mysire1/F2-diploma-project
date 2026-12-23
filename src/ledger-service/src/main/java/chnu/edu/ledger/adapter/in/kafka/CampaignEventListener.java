package chnu.edu.ledger.adapter.in.kafka;

import chnu.edu.ledger.application.InvestmentSagaOrchestrator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class CampaignEventListener {

    static final String INVESTMENT_RESERVED = "InvestmentReserved";

    private final InvestmentSagaOrchestrator orchestrator;
    private final ObjectMapper objectMapper;

    public CampaignEventListener(InvestmentSagaOrchestrator orchestrator, ObjectMapper objectMapper) {
        this.orchestrator = orchestrator;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(id = "ledger-saga", idIsGroup = false, groupId = InvestmentSagaOrchestrator.CONSUMER_GROUP,
            topics = "${ledger.topics.campaign-events}")
    public void onEvent(ConsumerRecord<String, String> record) throws IOException {
        JsonNode event = objectMapper.readTree(record.value());
        if (!INVESTMENT_RESERVED.equals(event.path("eventType").asText()) || !event.hasNonNull("eventId")) {
            return;
        }
        JsonNode payload = event.path("payload");
        orchestrator.start(UUID.fromString(event.path("eventId").asText()),
                new InvestmentSagaOrchestrator.InvestmentReserved(
                        UUID.fromString(payload.path("investmentId").asText()),
                        UUID.fromString(payload.path("campaignId").asText()),
                        UUID.fromString(payload.path("investorId").asText()),
                        payload.path("amountMinor").asLong(), payload.path("shares").asLong()));
    }
}
