package chnu.edu.distribution.application.port;

import java.util.UUID;

public interface PayoutGateway {

    void pay(String payoutRef, UUID beneficiaryId, long amountMinor);
}
