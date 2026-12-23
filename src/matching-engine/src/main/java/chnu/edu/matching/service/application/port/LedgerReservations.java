package chnu.edu.matching.service.application.port;

import chnu.edu.matching.Side;
import java.util.UUID;

public interface LedgerReservations {

    void reserve(UUID orderId, UUID ownerId, UUID instrumentId, Side side, long amount);

    void release(UUID orderId);

    void releaseEventually(UUID orderId);
}
