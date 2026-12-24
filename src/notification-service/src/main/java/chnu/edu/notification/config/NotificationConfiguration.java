package chnu.edu.notification.config;

import chnu.edu.notification.adapter.out.directory.TemplateRecipientDirectory;
import chnu.edu.notification.adapter.out.mail.SmtpMailGateway;
import chnu.edu.notification.application.NotificationService;
import com.fasterxml.jackson.core.JsonProcessingException;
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
        return new NotificationService(new TemplateRecipientDirectory(properties.recipientTemplate()),
                new SmtpMailGateway(sender, properties.from()), properties.deduplicationCapacity());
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
