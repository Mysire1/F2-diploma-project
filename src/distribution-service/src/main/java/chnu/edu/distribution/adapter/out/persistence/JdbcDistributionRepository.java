package chnu.edu.distribution.adapter.out.persistence;

import chnu.edu.distribution.application.port.DistributionRepository;
import chnu.edu.distribution.domain.Distribution;
import chnu.edu.distribution.domain.DistributionStatus;
import chnu.edu.distribution.domain.Holder;
import chnu.edu.distribution.domain.Payout;
import chnu.edu.distribution.domain.PayoutStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class JdbcDistributionRepository implements DistributionRepository {

    private static final String COLUMNS = "id, instrument_id, total_amount_minor, total_shares, record_date, status,"
            + " created_by, idempotency_key, created_at";

    private final JdbcTemplate jdbc;

    JdbcDistributionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<CampaignInfo> campaign(UUID campaignId) {
        return jdbc.query("SELECT campaign_id, issuer_user_id, status FROM campaigns WHERE campaign_id = ?",
                (rs, row) -> new CampaignInfo(rs.getObject("campaign_id", UUID.class),
                        rs.getObject("issuer_user_id", UUID.class), rs.getString("status")), campaignId)
                .stream().findFirst();
    }

    @Override
    public void saveCampaign(UUID campaignId, UUID issuerUserId, String status, Instant now) {
        jdbc.update("""
                INSERT INTO campaigns (campaign_id, issuer_user_id, status, updated_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (campaign_id) DO UPDATE SET status = EXCLUDED.status,
                    issuer_user_id = EXCLUDED.issuer_user_id, updated_at = EXCLUDED.updated_at
                """, campaignId, issuerUserId, status, Timestamp.from(now));
    }

    @Override
    public boolean markProcessed(String consumerGroup, UUID messageId, Instant now) {
        return jdbc.update("INSERT INTO processed_messages (consumer_group, message_id, processed_at)"
                + " VALUES (?, ?, ?) ON CONFLICT DO NOTHING", consumerGroup, messageId, Timestamp.from(now)) == 1;
    }

    @Override
    public boolean insert(Distribution d) {
        return jdbc.update("""
                INSERT INTO distributions (id, instrument_id, total_amount_minor, total_shares, record_date, status,
                                           created_by, idempotency_key, created_at)
                VALUES (?, ?, ?, ?, ?, CAST(? AS distribution_status), ?, ?, ?)
                """, d.id(), d.campaignId(), d.totalAmountMinor(), d.totalShares(), d.recordDate(), d.status().name(),
                d.createdBy(), d.idempotencyKey(), Timestamp.from(d.createdAt())) == 1;
    }

    @Override
    public Optional<Distribution> findByKey(UUID campaignId, String idempotencyKey) {
        return jdbc.query("SELECT " + COLUMNS + " FROM distributions WHERE instrument_id = ? AND idempotency_key = ?",
                this::map, campaignId, idempotencyKey).stream().findFirst();
    }

    @Override
    public Optional<Summary> summary(UUID distributionId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM distributions WHERE id = ?", this::map, distributionId)
                .stream().findFirst()
                .map(d -> new Summary(d, count(distributionId), paidAmount(distributionId)));
    }

    @Override
    public List<Distribution> lockByStatus(String status, int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM distributions WHERE status = CAST(? AS distribution_status)"
                + " ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED", this::map, status, limit);
    }

    @Override
    public void update(Distribution d) {
        jdbc.update("UPDATE distributions SET status = CAST(? AS distribution_status), total_shares = ?,"
                + " version = version + 1 WHERE id = ?", d.status().name(), d.totalShares(), d.id());
    }

    @Override
    public void insertRegister(UUID distributionId, List<Holder> holders, List<Payout> payouts) {
        for (Holder holder : holders) {
            jdbc.update("INSERT INTO holder_snapshots (distribution_id, holder_id, shares) VALUES (?, ?, ?)",
                    distributionId, holder.holderId(), holder.shares());
        }
        for (Payout payout : payouts) {
            jdbc.update("""
                    INSERT INTO payouts (distribution_id, holder_id, amount_minor, remainder_numerator,
                                         idempotency_key, status)
                    VALUES (?, ?, ?, ?, ?, 'PENDING')
                    """, distributionId, payout.holderId(), payout.amountMinor(), payout.remainderNumerator(),
                    payout.idempotencyKey());
        }
    }

    @Override
    public List<StoredPayout> lockPending(UUID distributionId, int limit) {
        return jdbc.query("""
                SELECT distribution_id, holder_id, amount_minor, idempotency_key, status FROM payouts
                WHERE distribution_id = ? AND status = 'PENDING' ORDER BY holder_id LIMIT ? FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new StoredPayout(rs.getObject("distribution_id", UUID.class),
                rs.getObject("holder_id", UUID.class), rs.getLong("amount_minor"), rs.getString("idempotency_key"),
                PayoutStatus.valueOf(rs.getString("status"))), distributionId, limit);
    }

    @Override
    public void markPaid(UUID distributionId, UUID holderId, Instant paidAt) {
        jdbc.update("UPDATE payouts SET status = 'PAID', paid_at = ? WHERE distribution_id = ? AND holder_id = ?",
                Timestamp.from(paidAt), distributionId, holderId);
    }

    @Override
    public long paidAmount(UUID distributionId) {
        Long paid = jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor), 0) FROM payouts"
                + " WHERE distribution_id = ? AND status = 'PAID'", Long.class, distributionId);
        return paid == null ? 0 : paid;
    }

    @Override
    public boolean hasUnpaid(UUID distributionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM payouts"
                + " WHERE distribution_id = ? AND status <> 'PAID')", Boolean.class, distributionId));
    }

    private int count(UUID distributionId) {
        Integer holders = jdbc.queryForObject("SELECT COUNT(*) FROM holder_snapshots WHERE distribution_id = ?",
                Integer.class, distributionId);
        return holders == null ? 0 : holders;
    }

    private Distribution map(ResultSet rs, int row) throws SQLException {
        return new Distribution(rs.getObject("id", UUID.class), rs.getObject("instrument_id", UUID.class),
                rs.getLong("total_amount_minor"), rs.getLong("total_shares"), rs.getDate("record_date").toLocalDate(),
                DistributionStatus.valueOf(rs.getString("status")), rs.getObject("created_by", UUID.class),
                rs.getString("idempotency_key"), rs.getTimestamp("created_at").toInstant());
    }
}
