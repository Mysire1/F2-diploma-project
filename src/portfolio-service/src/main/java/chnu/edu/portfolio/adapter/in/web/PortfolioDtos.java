package chnu.edu.portfolio.adapter.in.web;

import chnu.edu.portfolio.application.port.RiskProfileRepository;
import chnu.edu.portfolio.domain.PortfolioAllocator;
import chnu.edu.portfolio.domain.RiskQuestionnaire;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class PortfolioDtos {

    private PortfolioDtos() {
    }

    record Questionnaire(int version, List<RiskQuestionnaire.Question> questions) {
    }

    record RiskAnswers(@NotNull @Size(min = 5, max = 5) List<@NotNull @Min(1) @Max(3) Integer> answers) {
    }

    record RiskProfile(String profile, int score, int questionnaireVersion, Instant answeredAt) {

        static RiskProfile of(RiskProfileRepository.StoredRiskProfile stored) {
            return new RiskProfile(stored.profile().name(), stored.score(), stored.questionnaireVersion(),
                    stored.answeredAt());
        }
    }

    record ProposalRequest(@NotNull @Min(100_000) @Max(100_000_000) Long amountMinor) {
    }

    record Allocation(UUID campaignId, String title, String ratingClass, int score, long sharePriceMinor, long shares,
                      long amountMinor) {
    }

    record Proposal(String profile, long amountMinor, long allocatedMinor, List<Allocation> allocations) {

        static Proposal of(PortfolioAllocator.Proposal proposal) {
            return new Proposal(proposal.profile().name(), proposal.amountMinor(), proposal.allocatedMinor(),
                    proposal.allocations().stream()
                            .map(a -> new Allocation(a.offer().campaignId(), a.offer().title(),
                                    a.offer().ratingClass().name(), a.offer().score(), a.offer().sharePriceMinor(),
                                    a.shares(), a.amountMinor()))
                            .toList());
        }
    }
}
