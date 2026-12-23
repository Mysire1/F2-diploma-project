package chnu.edu.matching;

public record NewOrder(long orderId,
                       String traderId,
                       Side side,
                       OrderType type,
                       long price,
                       long quantity) {
}
