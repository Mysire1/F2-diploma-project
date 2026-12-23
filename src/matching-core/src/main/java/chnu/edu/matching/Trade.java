package chnu.edu.matching;

/** Угода між заявкою на купівлю та заявкою на продаж. Ціна — у мінімальних одиницях (копійках). */
public record Trade(long tradeId,
                    long buyOrderId,
                    long sellOrderId,
                    String buyerId,
                    String sellerId,
                    long price,
                    long quantity) {
}
