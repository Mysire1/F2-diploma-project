package chnu.edu.matching.service.adapter.in.web;

import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record PlaceOrderRequest(
        @NotNull Side side,
        @NotNull OrderType type,
        @Min(1) @Max(100_000_000) Long priceMinor,
        @NotNull @Min(1) @Max(1_000_000) Long quantity) {
}
