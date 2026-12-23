package chnu.edu.scoring.domain;

import java.time.LocalDate;

public interface RiskFactor {

    String name();

    int score(BusinessProfile profile, LocalDate asOf);
}
