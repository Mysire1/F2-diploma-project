package chnu.edu.notification.adapter.out.directory;

import chnu.edu.notification.application.port.RecipientDirectory;
import java.util.Optional;
import java.util.UUID;

public class TemplateRecipientDirectory implements RecipientDirectory {

    private final String template;

    public TemplateRecipientDirectory(String template) {
        if (!template.contains("{userId}")) {
            throw new IllegalArgumentException("Recipient template must contain {userId}");
        }
        this.template = template;
    }

    @Override
    public Optional<String> email(UUID userId) {
        return Optional.of(template.replace("{userId}", userId.toString()));
    }
}
