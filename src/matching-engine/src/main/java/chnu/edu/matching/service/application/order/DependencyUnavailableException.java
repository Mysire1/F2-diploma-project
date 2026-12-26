package chnu.edu.matching.service.application.order;

public class DependencyUnavailableException extends RuntimeException {

    private final boolean outcomeUnknown;

    public DependencyUnavailableException(String message, boolean outcomeUnknown, Throwable cause) {
        super(message, cause);
        this.outcomeUnknown = outcomeUnknown;
    }

    public boolean outcomeUnknown() {
        return outcomeUnknown;
    }
}
