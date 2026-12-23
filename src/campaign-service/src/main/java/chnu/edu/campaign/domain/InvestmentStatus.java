package chnu.edu.campaign.domain;

public enum InvestmentStatus {
    RESERVED,
    PAYMENT_PENDING,
    CONFIRMED,
    CANCELLED,
    FAILED;

    public boolean holdsRemaining() {
        return this == RESERVED || this == PAYMENT_PENDING || this == CONFIRMED;
    }
}
