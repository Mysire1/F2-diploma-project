package chnu.edu.ledger.adapter.out.persistence;

import chnu.edu.ledger.domain.EntryType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Заголовок операції; таблиця лише доповнюється (SRS-NFR-DATA-02). */
@Entity
@Immutable
@Table(name = "journal_entries")
class JournalEntryEntity {

    @Id
    UUID id;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "entry_type", nullable = false)
    EntryType entryType;

    @Column(name = "reference_id", nullable = false)
    UUID referenceId;

    @Column(name = "idempotency_key", nullable = false)
    String idempotencyKey;

    @Column(name = "created_at", nullable = false)
    Instant createdAt;
}
