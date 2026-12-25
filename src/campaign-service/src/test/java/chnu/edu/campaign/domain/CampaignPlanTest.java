package chnu.edu.campaign.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CampaignPlanTest {

    private static final Instant NOW = Instant.parse("2027-02-01T10:00:00Z");
    private static final UUID ISSUER = UUID.randomUUID();
    private static final UUID VERIFIER = UUID.randomUUID();
    private static final CampaignPlan.ContractTerms FORWARD =
            new CampaignPlan.ContractTerms("kg", 5_000_000L, 1500, null, null);
    private static final CampaignPlan.ContractTerms REVENUE =
            new CampaignPlan.ContractTerms(null, null, null, 800, 15_000);

    private static CampaignPlan plan(Campaign.ContractType type, CampaignPlan.ContractTerms terms, long target,
                                     Instant deadline, List<CampaignPlan.StagePlan> stages) {
        return new CampaignPlan("Пшениця", type, target, 10_000, deadline, terms, stages);
    }

    private static List<CampaignPlan.StagePlan> stages(int... bps) {
        return Arrays.stream(bps).mapToObj(bp -> new CampaignPlan.StagePlan("Етап", bp, VERIFIER))
                .toList();
    }

    private static void assertRejected(CampaignPlan plan, String slug) {
        assertThatThrownBy(() -> plan.validate(ISSUER, NOW))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.kind()).isEqualTo(DomainException.Kind.UNPROCESSABLE);
                    assertThat(e.slug()).isEqualTo(slug);
                });
    }

    @Test
    @DisplayName("SRS-FUN-01: forward and revenue share plans with full tranches are accepted")
    void acceptsValidPlans() {
        Instant deadline = NOW.plus(Duration.ofDays(30));

        assertThatCode(() -> plan(Campaign.ContractType.FORWARD, FORWARD, 1_000_000, deadline, stages(3000, 7000))
                .validate(ISSUER, NOW)).doesNotThrowAnyException();
        assertThatCode(() -> plan(Campaign.ContractType.REVENUE_SHARE, REVENUE, 1_000_000, deadline,
                stages(10_000)).validate(ISSUER, NOW)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SRS-FUN-01: terms must match the contract type")
    void checksTerms() {
        Instant deadline = NOW.plus(Duration.ofDays(30));

        assertRejected(plan(Campaign.ContractType.FORWARD, REVENUE, 1_000_000, deadline, stages(10_000)),
                "invalid-terms");
        assertRejected(plan(Campaign.ContractType.REVENUE_SHARE, FORWARD, 1_000_000, deadline, stages(10_000)),
                "invalid-terms");
        assertRejected(plan(Campaign.ContractType.FORWARD,
                new CampaignPlan.ContractTerms("kg", 1L, 100, null, 15_000), 1_000_000, deadline, stages(10_000)),
                "invalid-terms");
        assertRejected(plan(Campaign.ContractType.REVENUE_SHARE,
                new CampaignPlan.ContractTerms("kg", null, null, 800, 15_000), 1_000_000, deadline, stages(10_000)),
                "invalid-terms");
    }

    @Test
    @DisplayName("SRS-FUN-01: target multiple, deadline window, stage count, tranche sum and verifier are checked")
    void checksPlanRules() {
        Instant deadline = NOW.plus(Duration.ofDays(30));

        assertRejected(plan(Campaign.ContractType.FORWARD, FORWARD, 1_000_001, deadline, stages(10_000)),
                "target-not-multiple");
        assertRejected(plan(Campaign.ContractType.FORWARD, FORWARD, 1_000_000, NOW, stages(10_000)),
                "invalid-deadline");
        assertRejected(plan(Campaign.ContractType.FORWARD, FORWARD, 1_000_000, NOW.plus(Duration.ofDays(366)),
                stages(10_000)), "invalid-deadline");
        assertRejected(plan(Campaign.ContractType.FORWARD, FORWARD, 1_000_000, deadline, List.of()),
                "invalid-stages");
        assertRejected(plan(Campaign.ContractType.FORWARD, FORWARD, 1_000_000, deadline,
                Collections.nCopies(11, new CampaignPlan.StagePlan("Етап", 1000, VERIFIER))), "invalid-stages");
        assertRejected(plan(Campaign.ContractType.FORWARD, FORWARD, 1_000_000, deadline, stages(3000, 6000)),
                "tranches-not-full");
        assertRejected(plan(Campaign.ContractType.FORWARD, FORWARD, 1_000_000, deadline,
                List.of(new CampaignPlan.StagePlan("Етап", 10_000, ISSUER))), "issuer-as-verifier");
    }

    @Test
    @DisplayName("SRS-FUN-12: a pending or rejected stage can be submitted once; an approved one cannot")
    void submitsStages() {
        WorkStage pending = new WorkStage(UUID.randomUUID(), UUID.randomUUID(), 1, "Етап", 10_000,
                WorkStage.StageStatus.PENDING, VERIFIER, null, 0);

        WorkStage.Outcome submitted = pending.submit();
        WorkStage.Outcome again = submitted.stage().submit();
        WorkStage rejected = new WorkStage(pending.id(), pending.campaignId(), 1, "Етап", 10_000,
                WorkStage.StageStatus.REJECTED, VERIFIER, NOW, 3);
        WorkStage approved = new WorkStage(pending.id(), pending.campaignId(), 1, "Етап", 10_000,
                WorkStage.StageStatus.APPROVED, VERIFIER, NOW, 3);

        assertThat(submitted.changed()).isTrue();
        assertThat(submitted.stage().status()).isEqualTo(WorkStage.StageStatus.SUBMITTED);
        assertThat(submitted.stage().version()).isEqualTo(1);
        assertThat(again.changed()).isFalse();
        assertThat(rejected.submit().stage().status()).isEqualTo(WorkStage.StageStatus.SUBMITTED);
        assertThatThrownBy(approved::submit).isInstanceOf(DomainException.class);
    }
}
