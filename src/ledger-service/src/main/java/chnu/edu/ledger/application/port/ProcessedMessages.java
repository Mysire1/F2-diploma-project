package chnu.edu.ledger.application.port;

import java.time.Instant;
import java.util.UUID;

public interface ProcessedMessages {

    boolean markProcessed(String consumerGroup, UUID messageId, Instant now);
}
