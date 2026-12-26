package chnu.edu.ledger.application.port;

import chnu.edu.ledger.domain.Account;
import chnu.edu.ledger.domain.AccountType;
import chnu.edu.ledger.domain.JournalEntry;
import chnu.edu.ledger.domain.OwnerType;
import chnu.edu.ledger.domain.Reservation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LedgerRepository {

    Optional<Account> lockAccount(UUID ownerId, AccountType type, UUID instrumentId);

    Account lockOrCreateAccount(UUID ownerId, AccountType type, UUID instrumentId);

    Account lockOrCreateAccount(UUID ownerId, OwnerType ownerType, AccountType type, UUID instrumentId);

    Optional<Reservation> findReservation(UUID orderId);

    Optional<Reservation> lockReservation(UUID orderId);

    void record(JournalEntry entry, List<Account> balances);

    void insertReservation(Reservation reservation);

    void updateReservation(Reservation reservation);
}
