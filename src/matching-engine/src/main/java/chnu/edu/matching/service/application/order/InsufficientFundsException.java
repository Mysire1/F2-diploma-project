package chnu.edu.matching.service.application.order;

/** Нестача коштів (BUY) або часток (SELL) для резерву; API повертає 422 (AF-02A). */
public class InsufficientFundsException extends RuntimeException {

    public InsufficientFundsException(String message) {
        super(message);
    }
}
