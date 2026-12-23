package chnu.edu.ledger.application;

/** Резерв для {@code orderId} створено конкурентним запитом; запит повторюється для читання наявного резерву. */
public class DuplicateReservationException extends RuntimeException {

    public DuplicateReservationException(String message) {
        super(message);
    }
}
