package chnu.edu.matching.service.application.port;

import chnu.edu.matching.command.EngineCommand;
import java.util.UUID;

/** Вихідний порт: запис команди в журнал {@code orders.commands} з підтвердженням {@code acks = all}. */
public interface CommandJournal {

    /**
     * @throws chnu.edu.matching.service.application.order.DependencyUnavailableException запис не підтверджено
     *         за 2 с
     */
    void append(UUID instrumentId, EngineCommand command);
}
