package chnu.edu.ledger.application;

import chnu.edu.ledger.domain.saga.InvestmentSaga;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record SagaRecord(InvestmentSaga saga, UUID investorId, long shares, String paymentId, String paymentUrl,
                         Instant nextAttemptAt, String traceparent) {

    public SagaRecord {
        Objects.requireNonNull(saga, "saga");
        Objects.requireNonNull(investorId, "investorId");
        if (shares <= 0) {
            throw new IllegalArgumentException("shares must be positive");
        }
    }

    SagaRecord withPayment(String id, String url) {
        return new SagaRecord(saga, investorId, shares, id, url, nextAttemptAt, traceparent);
    }

    SagaRecord withNextAttemptAt(Instant at) {
        return new SagaRecord(saga, investorId, shares, paymentId, paymentUrl, at, traceparent);
    }
}
