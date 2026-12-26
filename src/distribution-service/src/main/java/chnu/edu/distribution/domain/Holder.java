package chnu.edu.distribution.domain;

import java.util.Objects;
import java.util.UUID;

public record Holder(UUID holderId, long shares) {

    public Holder {
        Objects.requireNonNull(holderId, "holderId");
        if (shares <= 0) {
            throw new IllegalArgumentException("shares must be positive for holder " + holderId);
        }
    }
}
