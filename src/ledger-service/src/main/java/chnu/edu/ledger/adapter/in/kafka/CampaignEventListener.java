package chnu.edu.ledger.adapter.in.kafka;

import chnu.edu.ledger.application.InvestmentSagaOrchestrator;
import chnu.edu.ledger.application.TrancheService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class CampaignEventListener {

    static final String INVESTMENT_RESERVED = "InvestmentReserved";

    private final InvestmentSagaOrchestrator orchestrator;
    private final TrancheService tranches;
    private final ObjectMapper objectMapper;

    public CampaignEventListener(InvestmentSagaOrchestrator orchestrator, TrancheService tranches,
                                 ObjectMapper objectMapper) {
        this.orchestrator = orchestrator;
        this.tranches = tranches;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(id = "ledger-saga", idIsGroup = false, groupId = InvestmentSagaOrchestrator.CONSUMER_GROUP,
            topics = "${ledger.topics.campaign-events}")
    public void onEvent(ConsumerRecord<String, String> record) throws IOException {
        JsonNode event = objectMapper.readTree(record.value());
        if ("StageApproved".equals(event.path("eventType").asString()) && event.hasNonNull("eventId")) {
            JsonNode stage = event.path("payload");
            tranches.release(UUID.fromString(event.path("eventId").asString()), new TrancheService.StageApproved(
                    UUID.fromString(stage.path("campaignId").asString()), UUID.fromString(stage.path("stageId").asString()),
                    UUID.fromString(stage.path("issuerUserId").asString()), stage.path("cumulativeTrancheBp").asInt()));
            return;
        }
        if (!INVESTMENT_RESERVED.equals(event.path("eventType").asString()) || !event.hasNonNull("eventId")) {
            return;
        }
        JsonNode payload = event.path("payload");
        orchestrator.start(UUID.fromString(event.path("eventId").asString()),
                new InvestmentSagaOrchestrator.InvestmentReserved(
                        UUID.fromString(payload.path("investmentId").asString()),
                        UUID.fromString(payload.path("campaignId").asString()),
                        UUID.fromString(payload.path("investorId").asString()),
                        payload.path("amountMinor").asLong(), payload.path("shares").asLong()));
    }
}
