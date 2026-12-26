package chnu.edu.campaign.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.campaign.domain.WorkStage.Decision;
import chnu.edu.campaign.domain.WorkStage.StageStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CampaignDomainTest {

    private static final Instant NOW = Instant.parse("2027-02-01T10:00:00Z");
    private static final UUID ISSUER_USER = new UUID(4, 4);
    private static final UUID INVESTOR = new UUID(7, 1);

    private static Campaign campaign(CampaignStatus status) {
        return new Campaign(new UUID(1, 1), new UUID(3, 3), ISSUER_USER, "Пшениця 2027",
                Campaign.ContractType.FORWARD, status, 100_000_000, 50_000, NOW.plusSeconds(86_400), 0);
    }

    private static DomainException.Kind kindOf(Runnable action) {
        try {
            action.run();
        } catch (DomainException e) {
            return e.kind();
        }
        throw new AssertionError("DomainException expected");
    }

    @Test
    @DisplayName("SRS-FUN-02: the lifecycle moves only along allowed transitions and records the actor")
    void allowedTransitions() {
        Campaign.Transition transition = campaign(CampaignStatus.FUNDRAISING)
                .transitionTo(CampaignStatus.ESCROW, ISSUER_USER, "fully funded", NOW);

        assertThat(transition.from()).isEqualTo(CampaignStatus.FUNDRAISING);
        assertThat(transition.to()).isEqualTo(CampaignStatus.ESCROW);
        assertThat(transition.actorId()).isEqualTo(ISSUER_USER);
        assertThat(CampaignStatus.DRAFT.canTransitionTo(CampaignStatus.FUNDRAISING)).isTrue();
        assertThat(CampaignStatus.DISTRIBUTION.canTransitionTo(CampaignStatus.COMPLETED)).isTrue();
    }

    @ParameterizedTest
    @EnumSource(CampaignStatus.class)
    @DisplayName("SRS-FUN-02: every transition outside the lifecycle is rejected with 409")
    void invalidTransitionsAreConflicts(CampaignStatus from) {
        for (CampaignStatus to : CampaignStatus.values()) {
            if (!from.canTransitionTo(to)) {
                assertThat(kindOf(() -> campaign(from).transitionTo(to, ISSUER_USER, null, NOW)))
                        .isEqualTo(DomainException.Kind.CONFLICT);
            }
        }
    }

    @Test
    @DisplayName("SRS-FUN-04, AF-01A: the amount must be in range and a multiple of the share price")
    void investmentRules() {
        Campaign open = campaign(CampaignStatus.FUNDRAISING);

        assertThat(open.sharesFor(250_000, INVESTOR, NOW)).isEqualTo(5);
        assertThat(kindOf(() -> open.sharesFor(260_000, INVESTOR, NOW))).isEqualTo(DomainException.Kind.UNPROCESSABLE);
        assertThat(kindOf(() -> open.sharesFor(50_000, INVESTOR, NOW))).isEqualTo(DomainException.Kind.UNPROCESSABLE);
        assertThat(kindOf(() -> open.sharesFor(250_000, ISSUER_USER, NOW))).isEqualTo(DomainException.Kind.FORBIDDEN);
        assertThat(kindOf(() -> open.sharesFor(250_000, INVESTOR, NOW.plusSeconds(86_400))))
                .isEqualTo(DomainException.Kind.CONFLICT);
        assertThat(kindOf(() -> campaign(CampaignStatus.ESCROW).sharesFor(250_000, INVESTOR, NOW)))
                .isEqualTo(DomainException.Kind.CONFLICT);
        assertThat(open.totalShares()).isEqualTo(2_000);
        assertThatThrownBy(() -> new Campaign(new UUID(1, 2), null, null, "x", Campaign.ContractType.FORWARD,
                CampaignStatus.DRAFT, 100, 30, NOW, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("SRS-FUN-05: saga events move the investment status once; repeats change nothing")
    void investmentTransitions() {
        Investment reserved = new Investment(new UUID(2, 1), new UUID(1, 1), INVESTOR, 250_000, 5,
                InvestmentStatus.RESERVED, "key-0001-aaaa-bbbb", null, NOW, NOW, 0);

        Investment pending = reserved.paymentPending("https://psp.local/pay/1", NOW);
        assertThat(pending.status()).isEqualTo(InvestmentStatus.PAYMENT_PENDING);
        assertThat(pending.paymentUrl()).isEqualTo("https://psp.local/pay/1");
        assertThat(pending.paymentPending("x", NOW)).isSameAs(pending);
        Investment confirmed = pending.confirmed(NOW);
        assertThat(confirmed.status()).isEqualTo(InvestmentStatus.CONFIRMED);
        assertThat(confirmed.failed(NOW)).isSameAs(confirmed);
        assertThat(confirmed.confirmed(NOW)).isSameAs(confirmed);
        Investment failed = reserved.failed(NOW);
        assertThat(failed.status()).isEqualTo(InvestmentStatus.FAILED);
        assertThat(failed.failed(NOW)).isSameAs(failed);
        assertThat(InvestmentStatus.FAILED.holdsRemaining()).isFalse();
        assertThat(InvestmentStatus.CONFIRMED.holdsRemaining()).isTrue();
    }

    @Test
    @DisplayName("SRS-FUN-12, DF-3: only the assigned verifier decides a SUBMITTED stage; repeats are idempotent")
    void stageDecision() {
        UUID verifier = new UUID(8, 1);
        WorkStage submitted = new WorkStage(new UUID(5, 1), new UUID(1, 1), 1, "Посів", 3_000, StageStatus.SUBMITTED,
                verifier, null, 0);

        WorkStage.Outcome approved = submitted.decide(Decision.APPROVED, null, verifier, NOW);
        assertThat(approved.changed()).isTrue();
        assertThat(approved.stage().status()).isEqualTo(StageStatus.APPROVED);
        assertThat(approved.stage().decidedAt()).isEqualTo(NOW);
        assertThat(approved.stage().decide(Decision.APPROVED, null, verifier, NOW).changed()).isFalse();
        assertThat(kindOf(() -> approved.stage().decide(Decision.REJECTED, "ні", verifier, NOW)))
                .isEqualTo(DomainException.Kind.CONFLICT);
        assertThat(kindOf(() -> submitted.decide(Decision.APPROVED, null, new UUID(8, 2), NOW)))
                .isEqualTo(DomainException.Kind.NOT_FOUND);
        assertThat(kindOf(() -> submitted.decide(Decision.REJECTED, " ", verifier, NOW)))
                .isEqualTo(DomainException.Kind.INVALID);
        DomainException e = new DomainException(DomainException.Kind.CONFLICT, "slug", "m");
        assertThat(e.slug()).isEqualTo("slug");
    }
}
