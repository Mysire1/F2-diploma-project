package chnu.edu.ledger.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** Проводка; таблиця лише доповнюється (SRS-NFR-DATA-02). */
@Entity
@Immutable
@Table(name = "postings")
class PostingEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @Column(name = "entry_id", nullable = false)
    UUID entryId;

    @Column(name = "account_id", nullable = false)
    UUID accountId;

    @Column(name = "amount_minor", nullable = false)
    long amountMinor;

    @Column(name = "created_at", nullable = false)
    Instant createdAt;
}
