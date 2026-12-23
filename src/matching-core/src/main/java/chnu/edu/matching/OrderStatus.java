package chnu.edu.matching;

/** Статус заявки після обробки рушієм. */
public enum OrderStatus {
    NEW,
    PARTIALLY_FILLED,
    FILLED,
    CANCELLED,
    REJECTED
}
