package chnu.edu.portfolio.application.port;

import chnu.edu.portfolio.domain.RiskProfileType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiskProfileRepository {

    record StoredRiskProfile(UUID investorId, RiskProfileType profile, int score, List<Integer> answers,
                             int questionnaireVersion, Instant answeredAt) {
    }

    void save(StoredRiskProfile profile);

    Optional<StoredRiskProfile> find(UUID investorId);
}
