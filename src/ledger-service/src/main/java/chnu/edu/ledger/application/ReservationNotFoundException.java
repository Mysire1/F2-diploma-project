package chnu.edu.ledger.application;

/** Резерву для заявки немає; API повертає 404. */
public class ReservationNotFoundException extends RuntimeException {

    public ReservationNotFoundException(String message) {
        super(message);
    }
}
