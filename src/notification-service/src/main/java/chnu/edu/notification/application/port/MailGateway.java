package chnu.edu.notification.application.port;

public interface MailGateway {

    void send(String to, String subject, String body);
}
