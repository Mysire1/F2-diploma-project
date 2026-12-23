package chnu.edu.campaign.domain;

/** Стан інвестиції (ENUM {@code investment_status}, схема {@code InvestmentStatus} контракту). */
public enum InvestmentStatus {
    RESERVED,
    PAYMENT_PENDING,
    CONFIRMED,
    CANCELLED,
    FAILED;

    /** Чи утримує інвестиція суму в межах залишку кампанії (2.7.4). */
    public boolean holdsRemaining() {
        return this == RESERVED || this == PAYMENT_PENDING || this == CONFIRMED;
    }
}
