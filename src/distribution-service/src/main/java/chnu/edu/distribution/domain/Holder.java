package chnu.edu.distribution.domain;

import java.util.Objects;
import java.util.UUID;

/** Власник часток на дату розподілу (рядок {@code holder_snapshots}): {@code H[i]} і {@code s[i]} алгоритму 2.6.6. */
public record Holder(UUID holderId, long shares) {

    public Holder {
        Objects.requireNonNull(holderId, "holderId");
        if (shares <= 0) {
            throw new IllegalArgumentException("shares must be positive for holder " + holderId);
        }
    }
}
