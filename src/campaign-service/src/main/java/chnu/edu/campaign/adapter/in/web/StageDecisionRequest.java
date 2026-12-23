package chnu.edu.campaign.adapter.in.web;

import chnu.edu.campaign.domain.WorkStage;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Схема {@code StageDecisionRequest}. */
public record StageDecisionRequest(@NotNull WorkStage.Decision decision, @Size(max = 500) String comment) {
}
