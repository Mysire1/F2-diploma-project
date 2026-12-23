package chnu.edu.ledger.adapter.in.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Схема {@code CreateReservationRequest} контракту; невідомі поля відхиляє Jackson (2.4.4). */
public record CreateReservationRequest(
        @NotNull UUID orderId,
        @NotNull UUID ownerId,
        @NotNull UUID instrumentId,
        @NotNull Side side,
        @NotNull @Min(1) @Max(Long.MAX_VALUE) Long amount) {

    public enum Side { BUY, SELL }
}
