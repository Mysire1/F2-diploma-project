package chnu.edu.matching.service.application.port;

import chnu.edu.matching.event.EngineEvent;
import java.util.List;

/** Вихідний порт: публікація подій рушія в топік подій у транзакції обробки команди. */
public interface EventPublisher {

    void publish(List<EngineEvent> events);
}
