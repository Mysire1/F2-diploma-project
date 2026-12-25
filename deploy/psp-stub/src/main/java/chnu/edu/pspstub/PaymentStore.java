package chnu.edu.pspstub;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Component;

@Component
public class PaymentStore {

    private final Map<UUID, Payment> byOrderRef = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> orderRefByPaymentId = new ConcurrentHashMap<>();
    private final Clock clock;

    PaymentStore(Clock clock) {
        this.clock = clock;
    }

    public record Created(Payment payment, boolean fresh) {
    }

    public Created create(UUID orderRef, long amountMinor, String traceparent) {
        Payment existing = byOrderRef.get(orderRef);
        if (existing != null) {
            return new Created(existing, false);
        }
        Payment candidate = new Payment(UUID.randomUUID(), orderRef, amountMinor, PaymentStatus.PENDING,
                clock.instant(), clock.instant(), traceparent);
        Payment stored = byOrderRef.putIfAbsent(orderRef, candidate);
        if (stored != null) {
            return new Created(stored, false);
        }
        orderRefByPaymentId.put(candidate.paymentId(), orderRef);
        return new Created(candidate, true);
    }

    public Optional<Payment> byOrderRef(UUID orderRef) {
        return Optional.ofNullable(byOrderRef.get(orderRef));
    }

    public Optional<Payment> byPaymentId(UUID paymentId) {
        return Optional.ofNullable(orderRefByPaymentId.get(paymentId)).map(byOrderRef::get);
    }

    public Optional<Payment> update(UUID orderRef, UnaryOperator<Payment> change) {
        return Optional.ofNullable(byOrderRef.computeIfPresent(orderRef, (key, payment) -> change.apply(payment)));
    }

    public Payment transition(Payment payment, PaymentStatus from, PaymentStatus to) {
        return update(payment.orderRef(), current -> current.status() == from
                ? current.withStatus(to, clock.instant()) : current).orElseThrow();
    }
}
