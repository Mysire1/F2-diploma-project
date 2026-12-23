package chnu.edu.matching;

import java.util.List;

public record ExecutionReport(long orderId,
                              OrderStatus status,
                              long filledQuantity,
                              long remainingQuantity,
                              List<Trade> trades,
                              String rejectReason) {

    public ExecutionReport {
        trades = List.copyOf(trades);
    }

    public static ExecutionReport rejected(long orderId, long quantity, String reason) {
        return new ExecutionReport(orderId, OrderStatus.REJECTED, 0, quantity, List.of(), reason);
    }
}
