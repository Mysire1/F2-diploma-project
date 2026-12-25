package chnu.edu.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.notification.adapter.out.directory.TemplateRecipientDirectory;
import chnu.edu.notification.application.NotificationService;
import chnu.edu.notification.domain.Notification;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NotificationServiceTest {

    private final List<String> sent = new ArrayList<>();

    @Test
    @DisplayName("SRS-NFR-REL-02: a redelivered event does not send the same notification twice")
    void deduplication() {
        NotificationService service = new NotificationService(
                new TemplateRecipientDirectory("{userId}@users.test"), (to, subject, body) -> sent.add(to), 2);
        UUID user = new UUID(5, 1);
        Notification first = new Notification(new UUID(1, 1), user, "s", "b");

        assertThat(service.send(List.of(first, first))).isEqualTo(1);
        assertThat(service.send(List.of(first))).isZero();
        service.send(List.of(new Notification(new UUID(1, 2), user, "s", "b"),
                new Notification(new UUID(1, 3), user, "s", "b")));
        assertThat(service.send(List.of(first))).isEqualTo(1);
        assertThat(sent).hasSize(4).allMatch(address -> address.equals(user + "@users.test"));
    }

    @Test
    @DisplayName("A user without an address is skipped; the template must contain the user id")
    void missingRecipient() {
        NotificationService service = new NotificationService(userId -> Optional.empty(),
                (to, subject, body) -> sent.add(to), 10);

        assertThat(service.send(List.of(new Notification(new UUID(1, 1), new UUID(5, 1), "s", "b")))).isZero();
        assertThat(sent).isEmpty();
        assertThatThrownBy(() -> new TemplateRecipientDirectory("fixed@users.test"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
