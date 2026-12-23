package chnu.edu.campaign.application;

/** Інвестицію з тим самим {@code (investorId, Idempotency-Key)} створено конкурентним запитом. */
public class DuplicateInvestmentException extends RuntimeException {

    public DuplicateInvestmentException(String message) {
        super(message);
    }
}
