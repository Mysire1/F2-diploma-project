package chnu.edu.ledger.application.port;

import chnu.edu.ledger.domain.Account;
import chnu.edu.ledger.domain.AccountType;
import chnu.edu.ledger.domain.JournalEntry;
import chnu.edu.ledger.domain.Reservation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Вихідний порт сховища Ledger DB (2.3, {@code LedgerRepository}). Методи {@code lock*} блокують рядок до
 * кінця транзакції ({@code SELECT ... FOR UPDATE}).
 */
public interface LedgerRepository {

    /** Блокує рахунок власника; для грошових рахунків {@code instrumentId} — {@code null}. */
    Optional<Account> lockAccount(UUID ownerId, AccountType type, UUID instrumentId);

    /** Створює рахунок інвестора з нульовим залишком, якщо його немає, і блокує його. */
    Account lockOrCreateAccount(UUID ownerId, AccountType type, UUID instrumentId);

    Optional<Reservation> findReservation(UUID orderId);

    Optional<Reservation> lockReservation(UUID orderId);

    /** Зберігає операцію з проводками й нові залишки рахунків однією транзакцією (Unit of Work). */
    void record(JournalEntry entry, List<Account> balances);

    void insertReservation(Reservation reservation);

    void updateReservation(Reservation reservation);
}
