package chnu.edu.ledger.adapter.out.persistence;

import chnu.edu.ledger.domain.AccountType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "accounts")
class AccountEntity {

    enum OwnerType { INVESTOR, ISSUER, PLATFORM }

    @Id
    UUID id;

    @Column(name = "owner_id", nullable = false)
    UUID ownerId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "owner_type", nullable = false)
    OwnerType ownerType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "account_type", nullable = false)
    AccountType accountType;

    @Column(name = "instrument_id")
    UUID instrumentId;

    @Column(name = "currency", columnDefinition = "char(3)")
    String currency;

    @Column(name = "balance_minor", nullable = false)
    long balanceMinor;

    @Column(name = "created_at", nullable = false)
    Instant createdAt;

    @Version
    int version;
}
