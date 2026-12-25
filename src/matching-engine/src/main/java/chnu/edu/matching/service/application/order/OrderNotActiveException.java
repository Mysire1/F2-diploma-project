package chnu.edu.matching.service.application.order;

public class OrderNotActiveException extends RuntimeException {

    public OrderNotActiveException(String message) {
        super(message);
    }
}
