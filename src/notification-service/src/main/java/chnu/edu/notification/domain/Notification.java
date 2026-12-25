package chnu.edu.notification.domain;

import java.util.Objects;
import java.util.UUID;

public record Notification(UUID eventId, UUID recipientId, String subject, String body) {

    public Notification {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(body, "body");
    }
}
