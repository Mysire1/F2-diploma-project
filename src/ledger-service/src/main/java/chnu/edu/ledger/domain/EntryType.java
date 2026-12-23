package chnu.edu.ledger.domain;

/** Тип бухгалтерської операції (ENUM {@code entry_type}, 2.7.2). */
public enum EntryType {
    INVESTMENT,
    TRANCHE_RELEASE,
    TRADE_SETTLEMENT,
    PAYOUT,
    REFUND,
    RESERVATION,
    RESERVATION_RELEASE
}
