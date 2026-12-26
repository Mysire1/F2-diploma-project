package chnu.edu.matching.service.application.port;

import chnu.edu.matching.service.application.CommandOutcome;

public interface ProcessedCommandListener {

    void onProcessed(CommandOutcome outcome);
}
