package chnu.edu.campaign.application;

/** Тимчасова недоступність бази або Redis; API повертає 503 з {@code Retry-After} (EF-01C). */
public class ServiceUnavailableException extends RuntimeException {

    public ServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
