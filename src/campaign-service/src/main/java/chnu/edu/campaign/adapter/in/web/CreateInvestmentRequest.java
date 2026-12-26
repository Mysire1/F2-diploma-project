package chnu.edu.campaign.adapter.in.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record CreateInvestmentRequest(@NotNull @Min(100_000) @Max(100_000_000) Long amountMinor) {
}
