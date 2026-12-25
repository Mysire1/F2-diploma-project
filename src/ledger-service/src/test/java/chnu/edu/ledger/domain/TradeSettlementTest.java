package chnu.edu.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TradeSettlementTest {

    private static final UUID BUYER = new UUID(1, 0);
    private static final UUID SELLER = new UUID(2, 0);
    private static final UUID INSTRUMENT = new UUID(9, 0);
    private static final Account BUYER_RESERVED = new Account(new UUID(1, 1), BUYER, AccountType.RESERVED_CASH,
            null, 520_000);
    private static final Account BUYER_CASH = new Account(new UUID(1, 2), BUYER, AccountType.CASH, null, 0);
    private static final Account BUYER_SHARES = new Account(new UUID(1, 3), BUYER, AccountType.SHARES, INSTRUMENT, 0);
    private static final Account SELLER_RESERVED = new Account(new UUID(2, 1), SELLER, AccountType.RESERVED_SHARES,
            INSTRUMENT, 10);
    private static final Account SELLER_CASH = new Account(new UUID(2, 2), SELLER, AccountType.CASH, null, 0);
    private static final Instant NOW = Instant.parse("2027-02-01T10:00:00Z");

    @Test
    @DisplayName("UC-02 step 7, SRS-FUN-13: cash, shares and the price improvement move in one balanced entry")
    void settlementWithPriceImprovement() {
        TradeSettlement settlement = new TradeSettlement(new UUID(7, 7), 50_000, 52_000, 10);

        JournalEntry entry = settlement.entry(new UUID(8, 8), BUYER_RESERVED, BUYER_CASH, BUYER_SHARES,
                SELLER_RESERVED, SELLER_CASH);

        assertThat(settlement.cost()).isEqualTo(500_000);
        assertThat(settlement.buyerReservedUse()).isEqualTo(520_000);
        assertThat(settlement.priceImprovement()).isEqualTo(20_000);
        assertThat(entry.type()).isEqualTo(EntryType.TRADE_SETTLEMENT);
        assertThat(entry.idempotencyKey()).isEqualTo("trade:" + new UUID(7, 7));
        assertThat(entry.postings()).containsExactly(
                new Posting(BUYER_RESERVED.id(), Unit.MONEY, -520_000),
                new Posting(SELLER_CASH.id(), Unit.MONEY, 500_000),
                new Posting(BUYER_CASH.id(), Unit.MONEY, 20_000),
                new Posting(SELLER_RESERVED.id(), Unit.SHARES, -10),
                new Posting(BUYER_SHARES.id(), Unit.SHARES, 10));
    }

    @Test
    @DisplayName("Without price improvement there is no refund posting; a missing buy price never refunds")
    void settlementAtLimitPrice() {
        JournalEntry atLimit = new TradeSettlement(new UUID(7, 1), 50_000, 50_000, 2).entry(new UUID(8, 1),
                BUYER_RESERVED, BUYER_CASH, BUYER_SHARES, SELLER_RESERVED, SELLER_CASH);
        TradeSettlement noLimit = new TradeSettlement(new UUID(7, 2), 50_000, 0, 2);

        assertThat(atLimit.postings()).hasSize(4);
        assertThat(noLimit.priceImprovement()).isZero();
    }

    @Test
    @DisplayName("Invalid trades and wrong accounts are rejected; overflow raises an exception (SRS-NFR-DATA-01)")
    void invalidSettlements() {
        assertThatThrownBy(() -> new TradeSettlement(new UUID(7, 3), 0, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TradeSettlement(new UUID(7, 3), 1, 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        TradeSettlement settlement = new TradeSettlement(new UUID(7, 4), 50_000, 50_000, 1);
        assertThatThrownBy(() -> settlement.entry(new UUID(8, 2), BUYER_CASH, BUYER_CASH, BUYER_SHARES,
                SELLER_RESERVED, SELLER_CASH)).isInstanceOf(IllegalArgumentException.class);
        Account otherShares = new Account(new UUID(1, 9), BUYER, AccountType.SHARES, new UUID(9, 9), 0);
        assertThatThrownBy(() -> settlement.entry(new UUID(8, 3), BUYER_RESERVED, BUYER_CASH, otherShares,
                SELLER_RESERVED, SELLER_CASH)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TradeSettlement(new UUID(7, 5), Long.MAX_VALUE, 0, 2).cost())
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    @DisplayName("SRS-FUN-14: a reservation is consumed in parts, becomes CONSUMED when exhausted, releases the rest")
    void reservationConsumption() {
        Reservation reservation = new Reservation(new UUID(3, 1), new UUID(3, 2), BUYER_RESERVED.id(), BUYER,
                AccountType.RESERVED_CASH, null, 520_000, 0, ReservationStatus.ACTIVE, NOW, NOW);

        Reservation partial = reservation.consume(208_000, NOW);
        assertThat(partial.status()).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(partial.remaining()).isEqualTo(312_000);
        assertThat(partial.released(NOW).status()).isEqualTo(ReservationStatus.RELEASED);
        Reservation full = partial.consume(312_000, NOW);
        assertThat(full.status()).isEqualTo(ReservationStatus.CONSUMED);
        assertThatThrownBy(() -> full.consume(1, NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> partial.consume(312_001, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Reservation(new UUID(3, 1), new UUID(3, 2), BUYER_RESERVED.id(), BUYER,
                AccountType.RESERVED_CASH, null, 10, 11, ReservationStatus.ACTIVE, NOW, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
