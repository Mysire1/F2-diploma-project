package chnu.edu.distribution.application.port;

import java.util.Map;
import java.util.UUID;

public interface EventPublisher {

    void publish(String aggregateType, UUID aggregateId, String eventType, Map<String, Object> payload);
}
