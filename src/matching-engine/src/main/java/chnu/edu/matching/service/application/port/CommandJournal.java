package chnu.edu.matching.service.application.port;

import chnu.edu.matching.command.EngineCommand;
import java.util.UUID;

public interface CommandJournal {

    void append(UUID instrumentId, EngineCommand command);
}
