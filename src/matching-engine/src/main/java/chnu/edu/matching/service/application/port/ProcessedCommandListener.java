package chnu.edu.matching.service.application.port;

import chnu.edu.matching.service.application.CommandOutcome;

/** Спостерігач команд, застосованих у режимі реального часу (не під час відтворення журналу). */
public interface ProcessedCommandListener {

    void onProcessed(CommandOutcome outcome);
}
