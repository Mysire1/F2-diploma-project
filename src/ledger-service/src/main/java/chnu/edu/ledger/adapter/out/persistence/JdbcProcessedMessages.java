package chnu.edu.ledger.adapter.out.persistence;

import chnu.edu.ledger.application.port.ProcessedMessages;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class JdbcProcessedMessages implements ProcessedMessages {

    private final JdbcTemplate jdbc;

    JdbcProcessedMessages(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean markProcessed(String consumerGroup, UUID messageId, Instant now) {
        return jdbc.update("INSERT INTO processed_messages (consumer_group, message_id, processed_at)"
                + " VALUES (?, ?, ?) ON CONFLICT DO NOTHING", consumerGroup, messageId, Timestamp.from(now)) == 1;
    }
}
