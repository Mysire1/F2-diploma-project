package chnu.edu.notification.application;

import chnu.edu.notification.application.port.MailGateway;
import chnu.edu.notification.application.port.RecipientDirectory;
import chnu.edu.notification.domain.Notification;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final RecipientDirectory directory;
    private final MailGateway mail;
    private final Set<String> recentlySent;

    public NotificationService(RecipientDirectory directory, MailGateway mail, int deduplicationCapacity) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.mail = Objects.requireNonNull(mail, "mail");
        this.recentlySent = Collections.newSetFromMap(Collections.synchronizedMap(
                new LinkedHashMap<String, Boolean>(16, 0.75f, false) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                        return size() > deduplicationCapacity;
                    }
                }));
    }

    public int send(List<Notification> notifications) {
        int sent = 0;
        for (Notification notification : notifications) {
            String key = notification.eventId() + ":" + notification.recipientId();
            if (recentlySent.contains(key)) {
                continue;
            }
            String address = directory.email(notification.recipientId()).orElse(null);
            if (address == null) {
                log.warn("No e-mail address for user {}, notification skipped", notification.recipientId());
                continue;
            }
            mail.send(address, notification.subject(), notification.body());
            recentlySent.add(key);
            sent++;
        }
        return sent;
    }
}
