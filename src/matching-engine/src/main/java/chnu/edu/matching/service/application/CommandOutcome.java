package chnu.edu.matching.service.application;

import chnu.edu.matching.KnownOrder;
import chnu.edu.matching.MatchResult;
import chnu.edu.matching.RestingOrder;
import chnu.edu.matching.command.EngineCommand;
import java.util.Optional;
import java.util.UUID;

public record CommandOutcome(
        UUID instrumentId,
        EngineCommand command,
        MatchResult result,
        Optional<RestingOrder> orderBefore,
        Optional<KnownOrder> knownOrder) {
}
