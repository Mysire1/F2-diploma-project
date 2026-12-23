package chnu.edu.ledger.domain;

/** Тип рахунку (ENUM {@code account_type}, 2.7.2). */
public enum AccountType {
    CASH,
    ESCROW,
    CLEARING,
    SHARES,
    RESERVED_CASH,
    RESERVED_SHARES;

    /** Рахунок резерву для рахунку-джерела під заявку (SRS-FUN-14). */
    public AccountType reserved() {
        return switch (this) {
            case CASH -> RESERVED_CASH;
            case SHARES -> RESERVED_SHARES;
            default -> throw new IllegalArgumentException(this + " cannot be reserved");
        };
    }

    /** Рахунок-джерело для рахунку резерву. */
    public AccountType source() {
        return switch (this) {
            case RESERVED_CASH -> CASH;
            case RESERVED_SHARES -> SHARES;
            default -> throw new IllegalArgumentException(this + " is not a reservation account");
        };
    }

    /** Частки обліковуються в штуках, решта рахунків — у копійках. */
    public boolean holdsShares() {
        return this == SHARES || this == RESERVED_SHARES;
    }
}
