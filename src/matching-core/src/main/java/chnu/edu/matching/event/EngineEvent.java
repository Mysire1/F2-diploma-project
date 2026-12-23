package chnu.edu.matching.event;

import java.util.UUID;

public sealed interface EngineEvent permits OrderAccepted, TradeExecuted, OrderCancelled, OrderRejected {

    UUID instrumentId();
}
