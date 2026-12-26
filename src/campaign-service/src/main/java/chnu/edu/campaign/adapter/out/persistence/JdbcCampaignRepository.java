package chnu.edu.campaign.adapter.out.persistence;

import chnu.edu.campaign.application.DuplicateInvestmentException;
import chnu.edu.campaign.application.port.CampaignRepository;
import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.CampaignPlan;
import chnu.edu.campaign.domain.CampaignStatus;
import chnu.edu.campaign.domain.Investment;
import chnu.edu.campaign.domain.InvestmentStatus;
import chnu.edu.campaign.domain.IssuerProfile;
import chnu.edu.campaign.domain.WorkStage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class JdbcCampaignRepository implements CampaignRepository {

    private static final String CAMPAIGN_COLUMNS = """
            c.id, c.issuer_id, i.user_id AS issuer_user_id, c.title, c.contract_type, c.status,
            c.target_amount_minor, c.share_price_minor, c.funding_deadline, c.version
            """;
    private static final String VIEW_SELECT = """
            SELECT c.id, c.issuer_id, i.user_id AS issuer_user_id, c.title, c.contract_type, c.status,
                c.target_amount_minor, c.share_price_minor, c.funding_deadline, c.version, c.created_at,
                i.legal_name, i.region_code, i.industry_code, i.founded_on,
                t.product_unit, t.product_quantity_milli, t.discount_bp, t.revenue_share_bp, t.return_cap_bp,
                (SELECT COALESCE(SUM(v.amount_minor), 0) FROM investments v WHERE v.campaign_id = c.id
                    AND v.status IN ('RESERVED', 'PAYMENT_PENDING', 'CONFIRMED')) AS raised_minor
            FROM campaigns c
            JOIN issuers i ON i.id = c.issuer_id
            LEFT JOIN contract_terms t ON t.campaign_id = c.id
            WHERE c.deleted_at IS NULL
            """;
    private static final String STAGE_COLUMNS =
            "id, campaign_id, seq, title, tranche_bp, status, verifier_id, decided_at, version";
    private static final String INVESTMENT_COLUMNS = """
            id, campaign_id, investor_id, amount_minor, shares, status, idempotency_key, payment_url,
            created_at, updated_at, version
            """;

    private final JdbcClient jdbc;

    JdbcCampaignRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Campaign> findCampaign(UUID campaignId) {
        return jdbc.sql("SELECT " + CAMPAIGN_COLUMNS + " FROM campaigns c JOIN issuers i ON i.id = c.issuer_id"
                        + " WHERE c.id = ? AND c.deleted_at IS NULL")
                .param(campaignId).query(JdbcCampaignRepository::campaign).optional();
    }

    @Override
    public Optional<Campaign> lockCampaign(UUID campaignId) {
        return jdbc.sql("SELECT " + CAMPAIGN_COLUMNS + " FROM campaigns c JOIN issuers i ON i.id = c.issuer_id"
                        + " WHERE c.id = ? AND c.deleted_at IS NULL FOR UPDATE OF c")
                .param(campaignId).query(JdbcCampaignRepository::campaign).optional();
    }

    @Override
    public void insertCampaign(Campaign campaign, Instant now) {
        jdbc.sql("""
                INSERT INTO campaigns (id, issuer_id, title, contract_type, status, target_amount_minor,
                    share_price_minor, total_shares, currency, funding_deadline, created_at, updated_at)
                VALUES (?, ?, ?, CAST(? AS contract_type), CAST(? AS campaign_status), ?, ?, ?, 'UAH', ?, ?, ?)
                """)
                .params(campaign.id(), campaign.issuerId(), campaign.title(), campaign.contractType().name(),
                        campaign.status().name(), campaign.targetAmountMinor(), campaign.sharePriceMinor(),
                        campaign.totalShares(), Timestamp.from(campaign.fundingDeadline()), Timestamp.from(now),
                        Timestamp.from(now))
                .update();
    }

    @Override
    public void updateCampaignStatus(Campaign.Transition transition) {
        jdbc.sql("UPDATE campaigns SET status = CAST(? AS campaign_status), updated_at = ?, version = version + 1"
                        + " WHERE id = ?")
                .params(transition.to().name(), Timestamp.from(transition.occurredAt()), transition.campaignId())
                .update();
        jdbc.sql("""
                INSERT INTO campaign_transitions (campaign_id, from_status, to_status, actor_id, reason, occurred_at)
                VALUES (?, CAST(? AS campaign_status), CAST(? AS campaign_status), ?, ?, ?)
                """)
                .params(transition.campaignId(), transition.from().name(), transition.to().name(),
                        transition.actorId(), transition.reason(), Timestamp.from(transition.occurredAt()))
                .update();
    }

    @Override
    public List<Campaign> fundraisingCampaigns() {
        return jdbc.sql("SELECT " + CAMPAIGN_COLUMNS + " FROM campaigns c JOIN issuers i ON i.id = c.issuer_id"
                        + " WHERE c.status = 'FUNDRAISING' AND c.deleted_at IS NULL")
                .query(JdbcCampaignRepository::campaign).list();
    }

    @Override
    public Optional<WorkStage> lockStage(UUID campaignId, UUID stageId) {
        return jdbc.sql("SELECT id, campaign_id, seq, title, tranche_bp, status, verifier_id, decided_at, version"
                        + " FROM work_stages WHERE id = ? AND campaign_id = ? FOR UPDATE")
                .params(stageId, campaignId).query(JdbcCampaignRepository::stage).optional();
    }

    @Override
    public void insertStage(WorkStage stage) {
        jdbc.sql("""
                INSERT INTO work_stages (id, campaign_id, seq, title, tranche_bp, status, verifier_id)
                VALUES (?, ?, ?, ?, ?, CAST(? AS stage_status), ?)
                """)
                .params(stage.id(), stage.campaignId(), stage.seq(), stage.title(), stage.trancheBp(),
                        stage.status().name(), stage.verifierId())
                .update();
    }

    @Override
    public void updateStage(WorkStage stage) {
        int updated = jdbc.sql("UPDATE work_stages SET status = CAST(? AS stage_status), decided_at = ?,"
                        + " version = ? WHERE id = ? AND version = ?")
                .params(stage.status().name(), timestamp(stage.decidedAt()), stage.version(), stage.id(),
                        stage.version() - 1)
                .update();
        requireUpdated(updated, "stage", stage.id());
    }

    @Override
    public int approvedTrancheBp(UUID campaignId) {
        return jdbc.sql("SELECT COALESCE(SUM(tranche_bp), 0) FROM work_stages WHERE campaign_id = ?"
                        + " AND status = 'APPROVED'")
                .params(campaignId)
                .query(Integer.class)
                .single();
    }

    @Override
    public Optional<Investment> findInvestmentByKey(UUID investorId, String idempotencyKey) {
        return jdbc.sql("SELECT " + INVESTMENT_COLUMNS + " FROM investments WHERE investor_id = ?"
                        + " AND idempotency_key = ?")
                .params(investorId, idempotencyKey).query(JdbcCampaignRepository::investment).optional();
    }

    @Override
    public Optional<Investment> findInvestment(UUID investmentId) {
        return jdbc.sql("SELECT " + INVESTMENT_COLUMNS + " FROM investments WHERE id = ?")
                .param(investmentId).query(JdbcCampaignRepository::investment).optional();
    }

    @Override
    public Optional<Investment> lockInvestment(UUID investmentId) {
        return jdbc.sql("SELECT " + INVESTMENT_COLUMNS + " FROM investments WHERE id = ? FOR UPDATE")
                .param(investmentId).query(JdbcCampaignRepository::investment).optional();
    }

    @Override
    public void insertInvestment(Investment investment) {
        try {
            jdbc.sql("""
                    INSERT INTO investments (id, campaign_id, investor_id, amount_minor, shares, status,
                        idempotency_key, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, CAST(? AS investment_status), ?, ?, ?)
                    """)
                    .params(investment.id(), investment.campaignId(), investment.investorId(),
                            investment.amountMinor(), investment.shares(), investment.status().name(),
                            investment.idempotencyKey(), Timestamp.from(investment.createdAt()),
                            Timestamp.from(investment.updatedAt()))
                    .update();
        } catch (DuplicateKeyException e) {
            throw new DuplicateInvestmentException("Investment with the same Idempotency-Key exists");
        }
    }

    @Override
    public void updateInvestment(Investment investment) {
        int updated = jdbc.sql("UPDATE investments SET status = CAST(? AS investment_status), payment_url = ?,"
                        + " updated_at = ?, version = ? WHERE id = ? AND version = ?")
                .params(investment.status().name(), investment.paymentUrl(), Timestamp.from(investment.updatedAt()),
                        investment.version(), investment.id(), investment.version() - 1)
                .update();
        requireUpdated(updated, "investment", investment.id());
    }

    @Override
    public List<Investment> listInvestments(UUID investorId, InvestmentStatus status, PageKey after, int limit) {
        StringBuilder sql = new StringBuilder("SELECT " + INVESTMENT_COLUMNS + " FROM investments"
                + " WHERE investor_id = :investor");
        if (status != null) {
            sql.append(" AND status = CAST(:status AS investment_status)");
        }
        if (after != null) {
            sql.append(" AND (created_at, id) < (:createdAt, :id)");
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit");
        JdbcClient.StatementSpec spec = jdbc.sql(sql.toString()).param("investor", investorId)
                .param("limit", limit);
        if (status != null) {
            spec = spec.param("status", status.name());
        }
        if (after != null) {
            spec = spec.param("createdAt", Timestamp.from(after.createdAt())).param("id", after.id());
        }
        return spec.query(JdbcCampaignRepository::investment).list();
    }

    @Override
    public long heldAmount(UUID campaignId) {
        return jdbc.sql("SELECT COALESCE(SUM(amount_minor), 0) FROM investments WHERE campaign_id = ?"
                        + " AND status IN ('RESERVED', 'PAYMENT_PENDING', 'CONFIRMED')")
                .param(campaignId).query(Long.class).single();
    }

    @Override
    public long confirmedAmount(UUID campaignId) {
        return jdbc.sql("SELECT COALESCE(SUM(amount_minor), 0) FROM investments WHERE campaign_id = ?"
                        + " AND status = 'CONFIRMED'")
                .param(campaignId).query(Long.class).single();
    }

    @Override
    public boolean markProcessed(String consumerGroup, UUID messageId, Instant now) {
        return jdbc.sql("INSERT INTO processed_messages (consumer_group, message_id, processed_at) VALUES (?, ?, ?)"
                        + " ON CONFLICT DO NOTHING")
                .params(consumerGroup, messageId, Timestamp.from(now))
                .update() == 1;
    }

    private static void requireUpdated(int updated, String what, UUID id) {
        if (updated != 1) {
            throw new IllegalStateException("Concurrent modification of " + what + " " + id);
        }
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    @Override
    public UUID upsertIssuer(UUID userId, IssuerProfile profile, UUID newIssuerId, Instant now) {
        jdbc.sql("""
                INSERT INTO issuers (id, user_id, legal_name, region_code, industry_code, founded_on, created_at,
                    updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id) DO NOTHING
                """)
                .params(newIssuerId, userId, profile.legalName(), profile.regionCode(), profile.industryCode(),
                        Date.valueOf(profile.foundedOn()), Timestamp.from(now), Timestamp.from(now))
                .update();
        return jdbc.sql("SELECT id FROM issuers WHERE user_id = ?").param(userId).query(UUID.class).single();
    }

    @Override
    public void insertTerms(UUID campaignId, CampaignPlan.ContractTerms terms) {
        jdbc.sql("""
                INSERT INTO contract_terms (campaign_id, product_unit, product_quantity_milli, discount_bp,
                    revenue_share_bp, return_cap_bp)
                VALUES (?, ?, ?, ?, ?, ?)
                """)
                .params(campaignId, terms.productUnit(), terms.productQuantityMilli(), terms.discountBp(),
                        terms.revenueShareBp(), terms.returnCapBp())
                .update();
    }

    @Override
    public Optional<CampaignView> findCampaignView(UUID campaignId) {
        return jdbc.sql(VIEW_SELECT + " AND c.id = ?").param(campaignId)
                .query(JdbcCampaignRepository::view).optional();
    }

    @Override
    public List<CampaignView> listCampaigns(UUID viewerId, boolean admin, CampaignStatus status, PageKey after,
                                            int limit) {
        StringBuilder sql = new StringBuilder(VIEW_SELECT);
        if (!admin) {
            sql.append(" AND (c.status <> 'DRAFT' OR i.user_id = :viewer)");
        }
        if (status != null) {
            sql.append(" AND c.status = CAST(:status AS campaign_status)");
        }
        if (after != null) {
            sql.append(" AND (c.created_at, c.id) < (:createdAt, :id)");
        }
        sql.append(" ORDER BY c.created_at DESC, c.id DESC LIMIT :limit");
        JdbcClient.StatementSpec spec = jdbc.sql(sql.toString()).param("limit", limit);
        if (!admin) {
            spec = spec.param("viewer", viewerId);
        }
        if (status != null) {
            spec = spec.param("status", status.name());
        }
        if (after != null) {
            spec = spec.param("createdAt", Timestamp.from(after.createdAt())).param("id", after.id());
        }
        return spec.query(JdbcCampaignRepository::view).list();
    }

    @Override
    public List<WorkStage> stages(UUID campaignId) {
        return jdbc.sql("SELECT " + STAGE_COLUMNS + " FROM work_stages WHERE campaign_id = ? ORDER BY seq")
                .param(campaignId).query(JdbcCampaignRepository::stage).list();
    }

    @Override
    public void submitStage(WorkStage stage, Instant now) {
        int updated = jdbc.sql("UPDATE work_stages SET status = CAST(? AS stage_status), submitted_at = ?,"
                        + " version = ? WHERE id = ? AND version = ?")
                .params(stage.status().name(), Timestamp.from(now), stage.version(), stage.id(),
                        stage.version() - 1)
                .update();
        requireUpdated(updated, "stage", stage.id());
    }

    private static CampaignView view(ResultSet rs, int row) throws SQLException {
        CampaignPlan.ContractTerms terms = new CampaignPlan.ContractTerms(rs.getString("product_unit"),
                rs.getObject("product_quantity_milli", Long.class), rs.getObject("discount_bp", Integer.class),
                rs.getObject("revenue_share_bp", Integer.class), rs.getObject("return_cap_bp", Integer.class));
        IssuerProfile issuer = new IssuerProfile(rs.getString("legal_name"), rs.getString("region_code"),
                rs.getString("industry_code"), rs.getDate("founded_on").toLocalDate());
        return new CampaignView(campaign(rs, row), instant(rs, "created_at"), rs.getLong("raised_minor"), terms,
                issuer);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Campaign campaign(ResultSet rs, int row) throws SQLException {
        return new Campaign(rs.getObject("id", UUID.class), rs.getObject("issuer_id", UUID.class),
                rs.getObject("issuer_user_id", UUID.class), rs.getString("title"),
                Campaign.ContractType.valueOf(rs.getString("contract_type")),
                CampaignStatus.valueOf(rs.getString("status")),
                rs.getLong("target_amount_minor"), rs.getLong("share_price_minor"), instant(rs, "funding_deadline"),
                rs.getInt("version"));
    }

    private static WorkStage stage(ResultSet rs, int row) throws SQLException {
        return new WorkStage(rs.getObject("id", UUID.class), rs.getObject("campaign_id", UUID.class),
                rs.getInt("seq"), rs.getString("title"), rs.getInt("tranche_bp"),
                WorkStage.StageStatus.valueOf(rs.getString("status")), rs.getObject("verifier_id", UUID.class),
                instant(rs, "decided_at"), rs.getInt("version"));
    }

    private static Investment investment(ResultSet rs, int row) throws SQLException {
        return new Investment(rs.getObject("id", UUID.class), rs.getObject("campaign_id", UUID.class),
                rs.getObject("investor_id", UUID.class), rs.getLong("amount_minor"), rs.getLong("shares"),
                InvestmentStatus.valueOf(rs.getString("status")), rs.getString("idempotency_key"),
                rs.getString("payment_url"), instant(rs, "created_at"), instant(rs, "updated_at"),
                rs.getInt("version"));
    }
}
