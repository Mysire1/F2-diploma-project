package chnu.edu.campaign.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record WorkStage(
        UUID id,
        UUID campaignId,
        int seq,
        String title,
        int trancheBp,
        StageStatus status,
        UUID verifierId,
        Instant decidedAt,
        int version) {

    public enum StageStatus { PENDING, SUBMITTED, APPROVED, REJECTED }

    public enum Decision { APPROVED, REJECTED }

    public WorkStage {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
    }

    public Outcome decide(Decision decision, String comment, UUID verifier, Instant now) {
        if (!verifier.equals(verifierId)) {
            throw new DomainException(DomainException.Kind.NOT_FOUND, "stage-not-found", "Stage " + id + " not found");
        }
        if (decision == Decision.REJECTED && (comment == null || comment.isBlank())) {
            throw new DomainException(DomainException.Kind.INVALID, "comment-required",
                    "comment is required for REJECTED");
        }
        StageStatus target = decision == Decision.APPROVED ? StageStatus.APPROVED : StageStatus.REJECTED;
        if (status == target) {
            return new Outcome(this, false);
        }
        if (status != StageStatus.SUBMITTED) {
            throw new DomainException(DomainException.Kind.CONFLICT, "stage-not-submitted",
                    "Stage " + id + " is " + status);
        }
        return new Outcome(new WorkStage(id, campaignId, seq, title, trancheBp, target, verifierId, now, version + 1),
                true);
    }

    public Outcome submit() {
        if (status == StageStatus.SUBMITTED) {
            return new Outcome(this, false);
        }
        if (status == StageStatus.APPROVED) {
            throw new DomainException(DomainException.Kind.CONFLICT, "stage-already-approved",
                    "Stage " + id + " is already approved");
        }
        return new Outcome(new WorkStage(id, campaignId, seq, title, trancheBp, StageStatus.SUBMITTED, verifierId,
                decidedAt, version + 1), true);
    }

    public record Outcome(WorkStage stage, boolean changed) {
    }
}
