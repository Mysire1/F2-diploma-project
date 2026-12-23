package chnu.edu.matching.service.adapter.in.web;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Тіло {@code POST /api/v1/instruments/{instrumentId}/orders} (схема {@code PlaceOrderRequest}). Обмеження
 * збігаються з {@code minimum}/{@code maximum} контракту; невідомі поля відхиляє Jackson (2.4.4).
 */
public record PlaceOrderRequest(
        @NotNull Side side,
        @NotNull OrderType type,
        @Min(1) @Max(100_000_000) Long priceMinor,
        @NotNull @Min(1) @Max(1_000_000) Long quantity) {
}
