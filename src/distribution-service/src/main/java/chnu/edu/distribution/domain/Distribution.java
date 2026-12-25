package chnu.edu.distribution.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

public record Distribution(UUID id, UUID campaignId, long totalAmountMinor, long totalShares, LocalDate recordDate,
                           DistributionStatus status, UUID createdBy, String idempotencyKey, Instant createdAt) {

    public Distribution {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(campaignId, "campaignId");
        Objects.requireNonNull(recordDate, "recordDate");
        Objects.requireNonNull(status, "status");
        if (totalAmountMinor < 0 || totalShares < 0) {
            throw new IllegalArgumentException("Amount and shares must not be negative");
        }
    }

    public Instant registerAsOf() {
        return recordDate.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    public Distribution paying(long shares) {
        require(DistributionStatus.PREPARED);
        return with(DistributionStatus.PAYING, shares);
    }

    public Distribution completed(long paidMinor) {
        require(DistributionStatus.PAYING);
        if (paidMinor != totalAmountMinor) {
            throw new IllegalStateException("Paid " + paidMinor + " of " + totalAmountMinor + " in " + id);
        }
        return with(DistributionStatus.COMPLETED, totalShares);
    }

    public Distribution failed() {
        return with(DistributionStatus.FAILED, totalShares);
    }

    private Distribution with(DistributionStatus next, long shares) {
        return new Distribution(id, campaignId, totalAmountMinor, shares, recordDate, next, createdBy, idempotencyKey,
                createdAt);
    }

    private void require(DistributionStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Distribution " + id + " is " + status);
        }
    }
}
