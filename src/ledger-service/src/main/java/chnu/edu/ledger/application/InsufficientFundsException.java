package chnu.edu.ledger.application;

/** Нестача коштів або часток на рахунку-джерелі; API повертає 422 (AF-02A). */
public class InsufficientFundsException extends RuntimeException {

    public InsufficientFundsException(String message) {
        super(message);
    }
}
