package chnu.edu.ledger.adapter.out.persistence;

import chnu.edu.common.id.UuidV7Generator;
import chnu.edu.ledger.application.DuplicateReservationException;
import chnu.edu.ledger.application.port.LedgerRepository;
import chnu.edu.ledger.domain.Account;
import chnu.edu.ledger.domain.AccountType;
import chnu.edu.ledger.domain.JournalEntry;
import chnu.edu.ledger.domain.OwnerType;
import chnu.edu.ledger.domain.Posting;
import chnu.edu.ledger.domain.Reservation;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

@Component
class JpaLedgerAdapter implements LedgerRepository {

    static final String CURRENCY = "UAH";

    private final Repositories.Accounts accounts;
    private final Repositories.JournalEntries entries;
    private final Repositories.Postings postings;
    private final Repositories.Reservations reservations;
    private final UuidV7Generator ids;
    private final Clock clock;

    JpaLedgerAdapter(Repositories.Accounts accounts, Repositories.JournalEntries entries,
                     Repositories.Postings postings, Repositories.Reservations reservations, UuidV7Generator ids,
                     Clock clock) {
        this.accounts = accounts;
        this.entries = entries;
        this.postings = postings;
        this.reservations = reservations;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    public Optional<Account> lockAccount(UUID ownerId, AccountType type, UUID instrumentId) {
        Optional<AccountEntity> entity = instrumentId != null
                ? accounts.lockShares(ownerId, type, instrumentId)
                : accounts.lockMoney(ownerId, type, CURRENCY);
        return entity.map(JpaLedgerAdapter::toDomain);
    }

    @Override
    public Account lockOrCreateAccount(UUID ownerId, AccountType type, UUID instrumentId) {
        return lockOrCreateAccount(ownerId, OwnerType.INVESTOR, type, instrumentId);
    }

    @Override
    public Account lockOrCreateAccount(UUID ownerId, OwnerType ownerType, AccountType type, UUID instrumentId) {
        accounts.insertIfAbsent(ids.next(), ownerId, ownerType.name(), type.name(), instrumentId,
                instrumentId == null ? CURRENCY : null);
        return lockAccount(ownerId, type, instrumentId).orElseThrow();
    }

    @Override
    public Optional<Reservation> findReservation(UUID orderId) {
        return reservations.findByOrderId(orderId).map(this::toDomain);
    }

    @Override
    public Optional<Reservation> lockReservation(UUID orderId) {
        return reservations.lockByOrderId(orderId).map(this::toDomain);
    }

    @Override
    public void record(JournalEntry entry, List<Account> balances) {
        Instant now = clock.instant();
        JournalEntryEntity header = new JournalEntryEntity();
        header.id = entry.id();
        header.entryType = entry.type();
        header.referenceId = entry.referenceId();
        header.idempotencyKey = entry.idempotencyKey();
        header.createdAt = now;
        entries.save(header);
        for (Posting posting : entry.postings()) {
            PostingEntity row = new PostingEntity();
            row.entryId = entry.id();
            row.accountId = posting.accountId();
            row.amountMinor = posting.amount();
            row.createdAt = now;
            postings.save(row);
        }
        for (Account account : balances) {
            AccountEntity row = accounts.findById(account.id()).orElseThrow();
            row.balanceMinor = account.balance();
        }
        accounts.flush();
    }

    @Override
    public void insertReservation(Reservation reservation) {
        ReservationEntity row = new ReservationEntity();
        row.id = reservation.id();
        row.accountId = reservation.accountId();
        row.orderId = reservation.orderId();
        row.amount = reservation.amount();
        row.consumed = reservation.consumed();
        row.status = reservation.status();
        row.createdAt = reservation.createdAt();
        row.updatedAt = reservation.updatedAt();
        try {
            reservations.saveAndFlush(row);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateReservationException("Reservation for order " + reservation.orderId() + " exists");
        }
    }

    @Override
    public void updateReservation(Reservation reservation) {
        ReservationEntity row = reservations.findById(reservation.id()).orElseThrow();
        row.status = reservation.status();
        row.consumed = reservation.consumed();
        row.updatedAt = reservation.updatedAt();
        reservations.flush();
    }

    private Reservation toDomain(ReservationEntity row) {
        AccountEntity account = accounts.findById(row.accountId).orElseThrow();
        return new Reservation(row.id, row.orderId, row.accountId, account.ownerId, account.accountType,
                account.instrumentId, row.amount, row.consumed, row.status, row.createdAt, row.updatedAt);
    }

    private static Account toDomain(AccountEntity row) {
        return new Account(row.id, row.ownerId, row.accountType, row.instrumentId, row.balanceMinor);
    }
}
