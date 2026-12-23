package chnu.edu.matching.service.application.order;

/** Заявку не знайдено або вона належить іншому власнику; API повертає 404 (захист від BOLA, 2.4.3). */
public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(String message) {
        super(message);
    }
}
