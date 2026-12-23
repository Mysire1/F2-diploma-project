package chnu.edu.ledger.adapter.out.persistence;

import chnu.edu.ledger.domain.AccountType;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Репозиторії Spring Data JPA; доступні лише адаптеру {@link JpaLedgerAdapter} і {@link OutboxRelay}. */
final class Repositories {

    private Repositories() {
    }

    interface Accounts extends JpaRepository<AccountEntity, UUID> {

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select a from AccountEntity a where a.ownerId = :owner and a.accountType = :type"
                + " and a.instrumentId is null and a.currency = :currency")
        Optional<AccountEntity> lockMoney(@Param("owner") UUID owner, @Param("type") AccountType type,
                                          @Param("currency") String currency);

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select a from AccountEntity a where a.ownerId = :owner and a.accountType = :type"
                + " and a.instrumentId = :instrument and a.currency is null")
        Optional<AccountEntity> lockShares(@Param("owner") UUID owner, @Param("type") AccountType type,
                                           @Param("instrument") UUID instrument);

        @Modifying
        @Query(value = "INSERT INTO accounts (id, owner_id, owner_type, account_type, instrument_id, currency,"
                + " balance_minor, created_at, version) VALUES (:id, :owner, 'INVESTOR', CAST(:type AS account_type),"
                + " :instrument, :currency, 0, now(), 0)"
                + " ON CONFLICT ON CONSTRAINT accounts_owner_type_currency_instrument_uk DO NOTHING",
                nativeQuery = true)
        void insertIfAbsent(@Param("id") UUID id, @Param("owner") UUID owner, @Param("type") String type,
                            @Param("instrument") UUID instrument, @Param("currency") String currency);
    }

    interface JournalEntries extends JpaRepository<JournalEntryEntity, UUID> {
    }

    interface Postings extends JpaRepository<PostingEntity, Long> {
    }

    interface Reservations extends JpaRepository<ReservationEntity, UUID> {

        Optional<ReservationEntity> findByOrderId(UUID orderId);

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select r from ReservationEntity r where r.orderId = :orderId")
        Optional<ReservationEntity> lockByOrderId(@Param("orderId") UUID orderId);
    }

    interface Outbox extends JpaRepository<OutboxEntity, UUID> {

        @Query(value = "SELECT * FROM ledger_outbox WHERE published_at IS NULL ORDER BY created_at"
                + " LIMIT :limit FOR UPDATE SKIP LOCKED", nativeQuery = true)
        List<OutboxEntity> lockUnpublished(@Param("limit") int limit);
    }
}
