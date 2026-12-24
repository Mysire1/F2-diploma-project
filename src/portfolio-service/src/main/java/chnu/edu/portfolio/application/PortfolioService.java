package chnu.edu.portfolio.application;

import chnu.edu.portfolio.application.port.RiskProfileRepository;
import chnu.edu.portfolio.application.port.ScoringGateway;
import chnu.edu.portfolio.domain.PortfolioAllocator;
import chnu.edu.portfolio.domain.RiskQuestionnaire;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class PortfolioService {

    private final RiskProfileRepository profiles;
    private final ScoringGateway scoring;
    private final Clock clock;

    public PortfolioService(RiskProfileRepository profiles, ScoringGateway scoring, Clock clock) {
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.scoring = Objects.requireNonNull(scoring, "scoring");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public RiskProfileRepository.StoredRiskProfile answer(UUID investorId, List<Integer> answers) {
        RiskQuestionnaire.Result result = RiskQuestionnaire.evaluate(answers);
        RiskProfileRepository.StoredRiskProfile stored = new RiskProfileRepository.StoredRiskProfile(investorId,
                result.profile(), result.score(), List.copyOf(answers), RiskQuestionnaire.VERSION,
                clock.instant().truncatedTo(ChronoUnit.MICROS));
        profiles.save(stored);
        return stored;
    }

    public Optional<RiskProfileRepository.StoredRiskProfile> profile(UUID investorId) {
        return profiles.find(investorId);
    }

    public PortfolioAllocator.Proposal propose(UUID investorId, long amountMinor) {
        RiskProfileRepository.StoredRiskProfile profile = profiles.find(investorId)
                .orElseThrow(() -> new RiskProfileRequiredException("Investor " + investorId + " has no risk profile"));
        return PortfolioAllocator.allocate(amountMinor, profile.profile(), scoring.fundraisingOffers());
    }
}
