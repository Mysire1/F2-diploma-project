package chnu.edu.ledger.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Бухгалтерська операція — частина {@code LedgerDomain} (2.3). Інваріант подвійного запису перевіряється до
 * звернення до бази: проводок не менше двох, а їх сума дорівнює нулю окремо для грошових рахунків і для
 * рахунків часток (SRS-FUN-10, SRS-NFR-REL-01). Той самий інваріант база перевіряє відкладеним тригером.
 */
public record JournalEntry(UUID id, EntryType type, UUID referenceId, String idempotencyKey, List<Posting> postings) {

    public JournalEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(referenceId, "referenceId");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        postings = List.copyOf(postings);
        if (postings.size() < 2) {
            throw new IllegalArgumentException("A journal entry needs at least two postings");
        }
        long money = 0;
        long shares = 0;
        for (Posting posting : postings) {
            if (posting.unit() == Unit.SHARES) {
                shares = Math.addExact(shares, posting.amount());
            } else {
                money = Math.addExact(money, posting.amount());
            }
        }
        if (money != 0 || shares != 0) {
            throw new IllegalArgumentException("Unbalanced journal entry: money " + money + ", shares " + shares);
        }
    }

    /** Переказ {@code amount} з рахунку {@code from} на рахунок {@code to} однією парою проводок. */
    public static JournalEntry transfer(UUID id, EntryType type, UUID referenceId, String idempotencyKey,
                                        Account from, Account to, long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Transfer amount must be positive");
        }
        if (from.unit() != to.unit()) {
            throw new IllegalArgumentException("Cannot transfer between money and share accounts");
        }
        return new JournalEntry(id, type, referenceId, idempotencyKey, List.of(
                new Posting(from.id(), from.unit(), -amount),
                new Posting(to.id(), to.unit(), amount)));
    }
}
