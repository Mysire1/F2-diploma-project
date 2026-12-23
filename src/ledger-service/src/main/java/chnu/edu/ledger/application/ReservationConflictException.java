package chnu.edu.ledger.application;

/** Резерв уже використано в розрахунку; звільнення неможливе, API повертає 409. */
public class ReservationConflictException extends RuntimeException {

    public ReservationConflictException(String message) {
        super(message);
    }
}
