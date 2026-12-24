package chnu.edu.ledger.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record TradeSettlement(UUID tradeId, long priceMinor, long buyPriceMinor, long quantity) {

    public TradeSettlement {
        Objects.requireNonNull(tradeId, "tradeId");
        if (priceMinor <= 0 || quantity <= 0 || buyPriceMinor < 0) {
            throw new IllegalArgumentException("Trade price and quantity must be positive");
        }
    }

    public long cost() {
        return Math.multiplyExact(priceMinor, quantity);
    }

    public long buyerReservedUse() {
        return Math.multiplyExact(Math.max(priceMinor, buyPriceMinor), quantity);
    }

    public long priceImprovement() {
        return buyerReservedUse() - cost();
    }

    public JournalEntry entry(UUID id, Account buyerReservedCash, Account buyerCash, Account buyerShares,
                              Account sellerReservedShares, Account sellerCash) {
        require(buyerReservedCash, AccountType.RESERVED_CASH);
        require(buyerCash, AccountType.CASH);
        require(buyerShares, AccountType.SHARES);
        require(sellerReservedShares, AccountType.RESERVED_SHARES);
        require(sellerCash, AccountType.CASH);
        if (!buyerShares.instrumentId().equals(sellerReservedShares.instrumentId())) {
            throw new IllegalArgumentException("Buyer and seller shares belong to different instruments");
        }
        List<Posting> postings = new ArrayList<>(List.of(
                new Posting(buyerReservedCash.id(), Unit.MONEY, -buyerReservedUse()),
                new Posting(sellerCash.id(), Unit.MONEY, cost())));
        if (priceImprovement() > 0) {
            postings.add(new Posting(buyerCash.id(), Unit.MONEY, priceImprovement()));
        }
        postings.add(new Posting(sellerReservedShares.id(), Unit.SHARES, -quantity));
        postings.add(new Posting(buyerShares.id(), Unit.SHARES, quantity));
        return new JournalEntry(id, EntryType.TRADE_SETTLEMENT, tradeId, "trade:" + tradeId, postings);
    }

    private static void require(Account account, AccountType type) {
        if (account.type() != type) {
            throw new IllegalArgumentException("Expected " + type + " account, got " + account.type());
        }
    }
}
