package chnu.edu.ledger.adapter.out.persistence;

import chnu.edu.ledger.application.port.TrancheRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class JdbcTrancheRepository implements TrancheRepository {

    private final JdbcTemplate jdbc;

    JdbcTrancheRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean exists(UUID stageId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM escrow_tranches WHERE stage_id = ?)", Boolean.class, stageId));
    }

    @Override
    public long releasedAmount(UUID escrowAccountId) {
        Long released = jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor), 0) FROM escrow_tranches"
                + " WHERE escrow_account_id = ? AND status = 'RELEASED'", Long.class, escrowAccountId);
        return released == null ? 0 : released;
    }

    @Override
    public void insertReleased(UUID id, UUID campaignId, UUID stageId, UUID escrowAccountId, long amountMinor,
                               UUID entryId, Instant releasedAt) {
        jdbc.update("""
                INSERT INTO escrow_tranches (id, campaign_id, stage_id, escrow_account_id, amount_minor, status,
                                             released_entry_id, released_at)
                VALUES (?, ?, ?, ?, ?, 'RELEASED', ?, ?)
                """, id, campaignId, stageId, escrowAccountId, amountMinor, entryId, Timestamp.from(releasedAt));
    }

    @Override
    public List<Holding> holders(UUID instrumentId, Instant asOf) {
        return jdbc.query("""
                SELECT a.owner_id, SUM(p.amount_minor) AS shares
                FROM postings p JOIN accounts a ON a.id = p.account_id
                WHERE a.instrument_id = ? AND a.account_type IN ('SHARES', 'RESERVED_SHARES')
                  AND p.created_at < ?
                GROUP BY a.owner_id
                HAVING SUM(p.amount_minor) > 0
                ORDER BY a.owner_id
                """, (rs, row) -> new Holding(rs.getObject("owner_id", UUID.class), rs.getLong("shares")),
                instrumentId, Timestamp.from(asOf));
    }
}
