package chnu.edu.campaign.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Інвестиція в кампанію (таблиця {@code investments}); переходи стану виконуються за подіями Saga. */
public record Investment(
        UUID id,
        UUID campaignId,
        UUID investorId,
        long amountMinor,
        long shares,
        InvestmentStatus status,
        String idempotencyKey,
        String paymentUrl,
        Instant createdAt,
        Instant updatedAt,
        int version) {

    public Investment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
    }

    /** {@code InvestmentPaymentPending}: RESERVED → PAYMENT_PENDING з адресою оплати. */
    public Investment paymentPending(String url, Instant now) {
        if (status != InvestmentStatus.RESERVED) {
            return this;
        }
        return with(InvestmentStatus.PAYMENT_PENDING, url, now);
    }

    /** {@code InvestmentConfirmed}: оплату проведено на ескроу. */
    public Investment confirmed(Instant now) {
        if (status == InvestmentStatus.RESERVED || status == InvestmentStatus.PAYMENT_PENDING) {
            return with(InvestmentStatus.CONFIRMED, paymentUrl, now);
        }
        return this;
    }

    /** {@code InvestmentFailed}: компенсація; сума повертається в залишок кампанії лише при першому переході. */
    public Investment failed(Instant now) {
        if (status == InvestmentStatus.RESERVED || status == InvestmentStatus.PAYMENT_PENDING) {
            return with(InvestmentStatus.FAILED, paymentUrl, now);
        }
        return this;
    }

    private Investment with(InvestmentStatus next, String url, Instant now) {
        return new Investment(id, campaignId, investorId, amountMinor, shares, next, idempotencyKey, url, createdAt,
                now, version + 1);
    }
}
