package chnu.edu.scoring.domain;

import java.time.LocalDate;

/**
 * Фактор бальної моделі (патерн Strategy, 2.1.2): повертає бал від 0 до 10 000, де більший бал означає
 * менший ризик. Новий фактор додається без зміни {@link ScoringModel}.
 */
public interface RiskFactor {

    String name();

    int score(BusinessProfile profile, LocalDate asOf);
}
