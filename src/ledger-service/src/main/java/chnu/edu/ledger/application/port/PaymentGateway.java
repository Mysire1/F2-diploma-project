package chnu.edu.ledger.application.port;

import chnu.edu.ledger.domain.saga.PaymentStatus;
import java.util.UUID;

public interface PaymentGateway {

    record Accepted(String paymentId, String paymentUrl) {
    }

    Accepted create(UUID investmentId, long amountMinor);

    PaymentStatus status(UUID investmentId);

    void cancel(UUID investmentId);

    void refund(UUID investmentId, long amountMinor);
}
