package chnu.edu.ledger.domain;

public enum AccountType {
    CASH,
    ESCROW,
    CLEARING,
    SHARES,
    RESERVED_CASH,
    RESERVED_SHARES;

    public AccountType reserved() {
        return switch (this) {
            case CASH -> RESERVED_CASH;
            case SHARES -> RESERVED_SHARES;
            default -> throw new IllegalArgumentException(this + " cannot be reserved");
        };
    }

    public AccountType source() {
        return switch (this) {
            case RESERVED_CASH -> CASH;
            case RESERVED_SHARES -> SHARES;
            default -> throw new IllegalArgumentException(this + " is not a reservation account");
        };
    }

    public boolean holdsShares() {
        return this == SHARES || this == RESERVED_SHARES;
    }
}
