package chnu.edu.matching.service.application.order;

/** Заявку вже виконано або скасовано; API повертає 409. */
public class OrderNotActiveException extends RuntimeException {

    public OrderNotActiveException(String message) {
        super(message);
    }
}
