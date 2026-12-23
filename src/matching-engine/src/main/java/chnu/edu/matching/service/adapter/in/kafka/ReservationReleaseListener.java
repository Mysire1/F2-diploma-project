package chnu.edu.matching.service.adapter.in.kafka;

import chnu.edu.matching.service.application.port.LedgerReservations;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class ReservationReleaseListener {

    private final LedgerReservations ledger;
    private final ObjectMapper objectMapper;

    public ReservationReleaseListener(LedgerReservations ledger, ObjectMapper objectMapper) {
        this.ledger = ledger;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(id = "reservation-release", idIsGroup = false, groupId = "${matching.release.group-id}",
            topics = "${matching.topics.events}", concurrency = "1", autoStartup = "${matching.release.enabled:true}")
    public void onEvent(ConsumerRecord<String, String> record) throws IOException {
        JsonNode event = objectMapper.readTree(record.value());
        if ("OrderCancelled".equals(event.path("eventType").asText())) {
            ledger.release(UUID.fromString(event.path("payload").path("orderId").asText()));
        }
    }
}
