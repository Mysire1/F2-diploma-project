package chnu.edu.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JournalEntryTest {

    private static final UUID OWNER = new UUID(7, 1);
    private static final Account CASH = new Account(new UUID(1, 1), OWNER, AccountType.CASH, null, 1_000);
    private static final Account RESERVED = new Account(new UUID(1, 2), OWNER, AccountType.RESERVED_CASH, null, 0);

    @Test
    @DisplayName("SRS-FUN-10: a transfer is a pair of postings with the same amount and opposite signs")
    void transferIsBalanced() {
        JournalEntry entry = JournalEntry.transfer(new UUID(2, 1), EntryType.RESERVATION, new UUID(3, 1), "k",
                CASH, RESERVED, 400);

        assertThat(entry.postings()).containsExactly(new Posting(CASH.id(), Unit.MONEY, -400),
                new Posting(RESERVED.id(), Unit.MONEY, 400));
    }

    @Test
    @DisplayName("SRS-NFR-REL-01: unbalanced entries, single postings, zero amounts and mixed units are rejected")
    void invariants() {
        UUID id = new UUID(2, 2);
        assertThatThrownBy(() -> new JournalEntry(id, EntryType.PAYOUT, id, "k",
                List.of(new Posting(CASH.id(), Unit.MONEY, -5), new Posting(RESERVED.id(),
                        Unit.MONEY, 4)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JournalEntry(id, EntryType.PAYOUT, id, "k",
                List.of(new Posting(CASH.id(), Unit.MONEY, -5)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Posting(CASH.id(), Unit.MONEY, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JournalEntry(id, EntryType.TRADE_SETTLEMENT, id, "k", List.of(
                new Posting(CASH.id(), Unit.MONEY, -5),
                new Posting(new UUID(1, 3), Unit.SHARES, 5)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JournalEntry.transfer(id, EntryType.PAYOUT, id, "k", CASH, RESERVED, 0))
                .isInstanceOf(IllegalArgumentException.class);
        Account shares = new Account(new UUID(1, 4), OWNER, AccountType.SHARES, new UUID(9, 9), 5);
        assertThatThrownBy(() -> JournalEntry.transfer(id, EntryType.PAYOUT, id, "k", shares, CASH, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Account(new UUID(1, 5), OWNER, AccountType.SHARES, null, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("SRS-NFR-DATA-01: balances never go negative except for the clearing account")
    void accountBalances() {
        assertThat(CASH.canDebit(1_000)).isTrue();
        assertThat(CASH.canDebit(1_001)).isFalse();
        assertThat(CASH.apply(-1_000).balance()).isZero();
        assertThatThrownBy(() -> CASH.apply(-1_001)).isInstanceOf(IllegalStateException.class);
        Account clearing = new Account(new UUID(1, 9), new UUID(0, 0), AccountType.CLEARING, null, 0);
        assertThat(clearing.canDebit(10)).isTrue();
        assertThat(clearing.apply(-10).balance()).isEqualTo(-10);
    }

    @Test
    @DisplayName("IM-16: a clearing account kept in shares mints shares with a negative balance")
    void shareClearing() {
        UUID instrument = new UUID(9, 9);
        Account clearing = new Account(new UUID(1, 6), new UUID(0, 0), AccountType.CLEARING, instrument, 0);
        Account holder = new Account(new UUID(1, 7), OWNER, AccountType.SHARES, instrument, 0);

        JournalEntry mint = JournalEntry.transfer(new UUID(2, 3), EntryType.INVESTMENT, new UUID(3, 3), "mint",
                clearing, holder, 10);

        assertThat(clearing.unit()).isEqualTo(Unit.SHARES);
        assertThat(mint.postings()).extracting(Posting::unit).containsOnly(Unit.SHARES);
        assertThat(clearing.apply(-10).balance()).isEqualTo(-10);
    }

    @Test
    void reservationAccountPairs() {
        assertThat(AccountType.CASH.reserved()).isEqualTo(AccountType.RESERVED_CASH);
        assertThat(AccountType.SHARES.reserved()).isEqualTo(AccountType.RESERVED_SHARES);
        assertThat(AccountType.RESERVED_CASH.source()).isEqualTo(AccountType.CASH);
        assertThat(AccountType.RESERVED_SHARES.source()).isEqualTo(AccountType.SHARES);
        assertThatThrownBy(AccountType.ESCROW::reserved).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(AccountType.CASH::source).isInstanceOf(IllegalArgumentException.class);
        assertThat(AccountType.RESERVED_SHARES.holdsShares()).isTrue();
    }

    @Test
    @DisplayName("SRS-FUN-10, SRS-FUN-11, IM-16: an investment credits escrow and issues shares, both units sum to zero")
    void investmentEntry() {
        UUID campaign = new UUID(9, 1);
        Account escrow = new Account(new UUID(4, 1), campaign, AccountType.ESCROW, null, 0);
        Account clearing = new Account(new UUID(4, 2), new UUID(0, 0), AccountType.CLEARING, null, 0);
        Account clearingShares = new Account(new UUID(4, 3), new UUID(0, 0), AccountType.CLEARING, campaign, 0);
        Account shares = new Account(new UUID(4, 4), OWNER, AccountType.SHARES, campaign, 0);
        UUID investment = new UUID(5, 1);

        JournalEntry entry = JournalEntry.investment(new UUID(2, 9), investment, escrow, clearing, 250_000,
                clearingShares, shares, 5);

        assertThat(entry.type()).isEqualTo(EntryType.INVESTMENT);
        assertThat(entry.idempotencyKey()).isEqualTo("investment:" + investment);
        assertThat(entry.postings()).containsExactly(new Posting(escrow.id(), Unit.MONEY, 250_000),
                new Posting(clearing.id(), Unit.MONEY, -250_000), new Posting(shares.id(), Unit.SHARES, 5),
                new Posting(clearingShares.id(), Unit.SHARES, -5));
        assertThatThrownBy(() -> JournalEntry.investment(new UUID(2, 9), investment, clearing, escrow, 250_000,
                clearingShares, shares, 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JournalEntry.investment(new UUID(2, 9), investment, escrow, clearing, 0,
                clearingShares, shares, 5)).isInstanceOf(IllegalArgumentException.class);
    }
}
