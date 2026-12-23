package chnu.edu.ledger.application.port;

import chnu.edu.ledger.application.SagaRecord;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SagaRepository {

    boolean markProcessed(String consumerGroup, UUID messageId, Instant now);

    boolean insert(SagaRecord record, Instant now);

    Optional<SagaRecord> lockByInvestment(UUID investmentId);

    List<SagaRecord> lockDuePaymentRequests(Instant now, int limit);

    List<SagaRecord> lockExpired(Instant now, int limit);

    void update(SagaRecord record, Instant now);
}
