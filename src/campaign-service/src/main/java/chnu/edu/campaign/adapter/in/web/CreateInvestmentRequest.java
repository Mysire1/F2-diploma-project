package chnu.edu.campaign.adapter.in.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Схема {@code CreateInvestmentRequest}: сума в копійках від 100 000 до 100 000 000. */
public record CreateInvestmentRequest(@NotNull @Min(100_000) @Max(100_000_000) Long amountMinor) {
}
