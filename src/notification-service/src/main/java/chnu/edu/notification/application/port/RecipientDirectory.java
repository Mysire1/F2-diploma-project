package chnu.edu.notification.application.port;

import java.util.Optional;
import java.util.UUID;

public interface RecipientDirectory {

    Optional<String> email(UUID userId);
}
