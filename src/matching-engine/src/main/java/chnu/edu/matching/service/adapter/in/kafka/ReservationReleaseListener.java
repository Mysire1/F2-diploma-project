package chnu.edu.matching.service.adapter.in.kafka;

import chnu.edu.matching.service.application.port.LedgerReservations;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Звільняє резерв Ledger після скасування заявки (SRS-FUN-16; AF-02B, крок 3): власником, через
 * Self-Trade Prevention або через відсутність ліквідності для ринкової заявки. Читає власні події рушія
 * з {@code matching.events}; offset фіксується лише після успішного виклику Ledger, тому за
 * недоступності Ledger звільнення повторюється, а не втрачається. Виклик ідемпотентний.
 */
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
