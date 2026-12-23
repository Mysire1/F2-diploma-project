package chnu.edu.matching.service.application.order;

/** Залежний сервіс або журнал недоступний; API повертає 503 з {@code Retry-After} (EF-02A, EF-02B). */
public class DependencyUnavailableException extends RuntimeException {

    private final boolean outcomeUnknown;

    public DependencyUnavailableException(String message, boolean outcomeUnknown, Throwable cause) {
        super(message, cause);
        this.outcomeUnknown = outcomeUnknown;
    }

    /** {@code true}, якщо операція могла виконатися (тайм-аут), і потрібна компенсація. */
    public boolean outcomeUnknown() {
        return outcomeUnknown;
    }
}
