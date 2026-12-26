package chnu.edu.portfolio.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PortfolioDomainTest {

    private static CampaignOffer offer(int n, int score, RatingClass ratingClass, long price) {
        return new CampaignOffer(new UUID(0, n), "Кампанія " + n, price, score, ratingClass, 1_000, 500);
    }

    @Test
    @DisplayName("SRS-FUN-08: answer sums 5-8, 9-11 and 12-15 give conservative, moderate and aggressive profiles")
    void questionnaire() {
        assertThat(RiskQuestionnaire.QUESTIONS).hasSize(5).allSatisfy(q -> assertThat(q.options()).hasSize(3));
        assertThat(RiskQuestionnaire.evaluate(List.of(1, 1, 1, 1, 1)))
                .isEqualTo(new RiskQuestionnaire.Result(RiskProfileType.CONSERVATIVE, 5));
        assertThat(RiskQuestionnaire.evaluate(List.of(2, 2, 2, 1, 1)).profile()).isEqualTo(RiskProfileType.CONSERVATIVE);
        assertThat(RiskQuestionnaire.evaluate(List.of(2, 2, 2, 2, 1)).profile()).isEqualTo(RiskProfileType.MODERATE);
        assertThat(RiskQuestionnaire.evaluate(List.of(3, 2, 2, 2, 2)).profile()).isEqualTo(RiskProfileType.MODERATE);
        assertThat(RiskQuestionnaire.evaluate(List.of(3, 3, 2, 2, 2)).profile()).isEqualTo(RiskProfileType.AGGRESSIVE);
        assertThatThrownBy(() -> RiskQuestionnaire.evaluate(List.of(1, 1, 1, 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RiskQuestionnaire.evaluate(List.of(1, 1, 1, 1, 4)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RiskQuestionnaire.evaluate(Arrays.asList(1, 1, null, 1, 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("SRS-FUN-09: the amount is split by score among campaigns allowed by the profile")
    void allocationByProfile() {
        List<CampaignOffer> offers = List.of(offer(1, 9_000, RatingClass.A, 50_000), offer(2, 8_200, RatingClass.A,
                10_000), offer(3, 7_000, RatingClass.B, 25_000), offer(4, 5_000, RatingClass.C, 10_000),
                offer(5, 3_000, RatingClass.D, 10_000));

        PortfolioAllocator.Proposal conservative = PortfolioAllocator.allocate(1_000_000,
                RiskProfileType.CONSERVATIVE, offers);
        PortfolioAllocator.Proposal aggressive = PortfolioAllocator.allocate(1_000_000, RiskProfileType.AGGRESSIVE,
                offers);

        assertThat(conservative.allocations()).extracting(a -> a.offer().ratingClass()).containsOnly(RatingClass.A);
        assertThat(conservative.allocatedMinor()).isEqualTo(1_000_000);
        assertThat(conservative.allocations()).extracting(a -> a.offer().score()).containsExactly(9_000, 8_200);
        assertThat(conservative.allocations()).extracting(PortfolioAllocator.Allocation::amountMinor)
                .containsExactly(500_000L, 500_000L);
        assertThat(aggressive.allocations()).extracting(a -> a.offer().ratingClass())
                .containsExactly(RatingClass.A, RatingClass.A, RatingClass.B, RatingClass.C);
        assertThat(aggressive.allocations()).allSatisfy(a ->
                assertThat(a.amountMinor()).isEqualTo(a.shares() * a.offer().sharePriceMinor()));
    }

    @Test
    @DisplayName("Allocations below the minimum investment are dropped; no eligible campaign gives an empty proposal")
    void minimumAndEmpty() {
        List<CampaignOffer> offers = List.of(offer(1, 9_000, RatingClass.A, 10_000), offer(2, 1_000, RatingClass.A,
                10_000));

        PortfolioAllocator.Proposal proposal = PortfolioAllocator.allocate(500_000, RiskProfileType.CONSERVATIVE,
                offers);
        PortfolioAllocator.Proposal empty = PortfolioAllocator.allocate(500_000, RiskProfileType.CONSERVATIVE,
                List.of(offer(3, 7_000, RatingClass.B, 10_000)));
        PortfolioAllocator.Proposal tooExpensive = PortfolioAllocator.allocate(100_000, RiskProfileType.AGGRESSIVE,
                List.of(offer(4, 9_000, RatingClass.A, 150_000)));

        assertThat(proposal.allocations()).singleElement()
                .satisfies(a -> assertThat(a.amountMinor()).isEqualTo(500_000));
        assertThat(empty.allocations()).isEmpty();
        assertThat(empty.allocatedMinor()).isZero();
        assertThat(tooExpensive.allocations()).isEmpty();
        assertThatThrownBy(() -> PortfolioAllocator.allocate(99_999, RiskProfileType.MODERATE, offers))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CampaignOffer(new UUID(0, 9), "x", 0, 1, RatingClass.A, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Provide
    Arbitrary<List<CampaignOffer>> offers() {
        Arbitrary<CampaignOffer> offer = Combinators.combine(
                Arbitraries.integers().between(1, 1_000_000),
                Arbitraries.integers().between(0, 10_000),
                Arbitraries.of(RatingClass.values()),
                Arbitraries.longs().between(1, 200_000)).as(PortfolioDomainTest::offer);
        return offer.list().ofMaxSize(12).uniqueElements(CampaignOffer::campaignId);
    }

    @Property(tries = 500)
    @Label("SRS-FUN-09, SRS-NFR-DATA-01: allocations are whole shares, respect the profile and never exceed the amount")
    void allocationInvariants(@ForAll @LongRange(min = 100_000, max = 100_000_000) long amount,
                              @ForAll RiskProfileType profile, @ForAll("offers") List<CampaignOffer> offers) {
        PortfolioAllocator.Proposal proposal = PortfolioAllocator.allocate(amount, profile, offers);

        long sum = 0;
        List<Long> prices = new ArrayList<>();
        for (PortfolioAllocator.Allocation allocation : proposal.allocations()) {
            assertThat(profile.allows(allocation.offer().ratingClass())).isTrue();
            assertThat(allocation.amountMinor())
                    .isEqualTo(allocation.shares() * allocation.offer().sharePriceMinor())
                    .isGreaterThanOrEqualTo(PortfolioAllocator.MIN_INVESTMENT_MINOR);
            sum += allocation.amountMinor();
            prices.add(allocation.offer().sharePriceMinor());
        }
        assertThat(proposal.allocations()).hasSizeLessThanOrEqualTo(PortfolioAllocator.MAX_CAMPAIGNS);
        assertThat(sum).isEqualTo(proposal.allocatedMinor()).isLessThanOrEqualTo(amount);
        if (!prices.isEmpty()) {
            assertThat(amount - sum).isLessThan(prices.stream().mapToLong(Long::longValue).min().orElseThrow());
        }
    }
}
