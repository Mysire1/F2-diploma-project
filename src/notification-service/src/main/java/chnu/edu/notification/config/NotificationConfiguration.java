package chnu.edu.notification.config;

import chnu.edu.notification.adapter.out.directory.KeycloakRecipientDirectory;
import chnu.edu.notification.adapter.out.directory.TemplateRecipientDirectory;
import chnu.edu.notification.adapter.out.mail.SmtpMailGateway;
import chnu.edu.notification.application.NotificationService;
import chnu.edu.notification.application.port.RecipientDirectory;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
@EnableConfigurationProperties(NotificationProperties.class)
public class NotificationConfiguration {

    @Bean
    NotificationService notificationService(JavaMailSender sender, NotificationProperties properties) {
        return new NotificationService(recipientDirectory(properties.directory()),
                new SmtpMailGateway(sender, properties.from()), properties.deduplicationCapacity());
    }

    static RecipientDirectory recipientDirectory(NotificationProperties.Directory directory) {
        return switch (directory.type()) {
            case TEMPLATE -> new TemplateRecipientDirectory(directory.recipientTemplate());
            case KEYCLOAK -> new KeycloakRecipientDirectory(directory.adminRealmUrl(), directory.tokenUri(),
                    directory.clientId(), directory.clientSecret(), Clock.systemUTC());
        };
    }

    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxInterval(10_000);
        backOff.setMaxElapsedTime(50_000);
        DefaultErrorHandler handler = new DefaultErrorHandler(backOff);
        handler.addNotRetryableExceptions(JsonProcessingException.class, IllegalArgumentException.class);
        return handler;
    }
}
