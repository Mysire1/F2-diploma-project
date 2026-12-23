package chnu.edu.campaign.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Етап робіт з часткою траншу (таблиця {@code work_stages}, SRS-FUN-12). */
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

    /**
     * Рішення верифікатора (DF-3): лише призначений верифікатор (інакше 404), етап у стані SUBMITTED
     * (інакше 409); повторне те саме рішення ідемпотентне; для REJECTED обов'язковий коментар (400).
     */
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

    /** Результат рішення: {@code changed = false} для повторного запиту. */
    public record Outcome(WorkStage stage, boolean changed) {
    }
}
