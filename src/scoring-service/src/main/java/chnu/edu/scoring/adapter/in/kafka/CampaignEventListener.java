package chnu.edu.scoring.adapter.in.kafka;

import chnu.edu.scoring.application.ScoringService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class CampaignEventListener {

    private final ScoringService scoring;
    private final ObjectMapper objectMapper;

    public CampaignEventListener(ScoringService scoring, ObjectMapper objectMapper) {
        this.scoring = scoring;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(id = "scoring-campaigns", idIsGroup = false, groupId = ScoringService.CONSUMER_GROUP,
            topics = "${scoring.topics.campaign-events}")
    public void onEvent(ConsumerRecord<String, String> record) throws IOException {
        JsonNode event = objectMapper.readTree(record.value());
        if (!"CampaignStatusChanged".equals(event.path("eventType").asText()) || !event.hasNonNull("eventId")) {
            return;
        }
        JsonNode payload = event.path("payload");
        scoring.onCampaignStatusChanged(UUID.fromString(event.path("eventId").asText()),
                UUID.fromString(payload.path("campaignId").asText()), payload.path("to").asText(),
                payload.hasNonNull("title") ? payload.path("title").asText() : null,
                payload.hasNonNull("sharePriceMinor") ? payload.path("sharePriceMinor").asLong() : null);
    }
}
