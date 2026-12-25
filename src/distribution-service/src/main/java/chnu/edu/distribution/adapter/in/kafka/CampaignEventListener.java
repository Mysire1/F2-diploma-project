package chnu.edu.distribution.adapter.in.kafka;

import chnu.edu.distribution.application.DistributionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class CampaignEventListener {

    private final DistributionService distributions;
    private final ObjectMapper objectMapper;

    public CampaignEventListener(DistributionService distributions, ObjectMapper objectMapper) {
        this.distributions = distributions;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(id = "distribution-campaigns", idIsGroup = false, groupId = DistributionService.CONSUMER_GROUP,
            topics = "${distribution.topics.campaign-events}")
    public void onEvent(ConsumerRecord<String, String> record) throws IOException {
        JsonNode event = objectMapper.readTree(record.value());
        JsonNode payload = event.path("payload");
        if (!"CampaignStatusChanged".equals(event.path("eventType").asText()) || !event.hasNonNull("eventId")
                || !payload.hasNonNull("issuerUserId")) {
            return;
        }
        distributions.onCampaignStatusChanged(UUID.fromString(event.path("eventId").asText()),
                UUID.fromString(payload.path("campaignId").asText()),
                UUID.fromString(payload.path("issuerUserId").asText()), payload.path("to").asText());
    }
}
