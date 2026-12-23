package chnu.edu.campaign.adapter.in.web;

import chnu.edu.campaign.domain.Investment;
import chnu.edu.campaign.domain.InvestmentStatus;
import chnu.edu.campaign.domain.WorkStage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Схеми відповідей {@code Investment}, {@code InvestmentPage}, {@code WorkStage} контракту. */
final class Responses {

    private Responses() {
    }

    record InvestmentResponse(UUID id, UUID campaignId, UUID investorId, long amountMinor, long shares,
                              InvestmentStatus status, String paymentUrl, Instant createdAt, Instant updatedAt) {
        static InvestmentResponse of(Investment i) {
            return new InvestmentResponse(i.id(), i.campaignId(), i.investorId(), i.amountMinor(), i.shares(),
                    i.status(), i.paymentUrl(), i.createdAt(), i.updatedAt());
        }
    }

    record InvestmentPageResponse(List<InvestmentResponse> items, String nextCursor) {
    }

    record WorkStageResponse(UUID id, UUID campaignId, int seq, String title, int trancheBp,
                             WorkStage.StageStatus status, UUID verifierId, Instant decidedAt) {
        static WorkStageResponse of(WorkStage s) {
            return new WorkStageResponse(s.id(), s.campaignId(), s.seq(), s.title(), s.trancheBp(), s.status(),
                    s.verifierId(), s.decidedAt());
        }
    }
}
