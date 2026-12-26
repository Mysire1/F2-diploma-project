package chnu.edu.portfolio.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class PortfolioAllocator {

    public static final long MIN_INVESTMENT_MINOR = 100_000;
    public static final long MAX_INVESTMENT_MINOR = 100_000_000;
    public static final int MAX_CAMPAIGNS = 5;

    public record Allocation(CampaignOffer offer, long shares, long amountMinor) {
    }

    public record Proposal(RiskProfileType profile, long amountMinor, long allocatedMinor,
                           List<Allocation> allocations) {
    }

    private static final Comparator<CampaignOffer> BY_SCORE = Comparator.comparingInt(CampaignOffer::score)
            .reversed().thenComparing(CampaignOffer::campaignId);

    private PortfolioAllocator() {
    }

    public static Proposal allocate(long amountMinor, RiskProfileType profile, List<CampaignOffer> offers) {
        Objects.requireNonNull(profile, "profile");
        if (amountMinor < MIN_INVESTMENT_MINOR || amountMinor > MAX_INVESTMENT_MINOR) {
            throw new IllegalArgumentException("Amount must be between 100000 and 100000000 minor units");
        }
        List<CampaignOffer> chosen = new ArrayList<>(offers.stream()
                .filter(offer -> profile.allows(offer.ratingClass()) && offer.score() > 0)
                .filter(offer -> offer.sharePriceMinor() <= amountMinor)
                .sorted(BY_SCORE)
                .limit(MAX_CAMPAIGNS)
                .toList());
        while (!chosen.isEmpty()) {
            long[] ideal = ideal(amountMinor, chosen);
            CampaignOffer tooSmall = null;
            for (int i = chosen.size() - 1; i >= 0 && tooSmall == null; i--) {
                CampaignOffer offer = chosen.get(i);
                if (ideal[i] / offer.sharePriceMinor() * offer.sharePriceMinor() < MIN_INVESTMENT_MINOR) {
                    tooSmall = offer;
                }
            }
            if (tooSmall == null) {
                return fill(amountMinor, profile, chosen, ideal);
            }
            chosen.remove(tooSmall);
        }
        return new Proposal(profile, amountMinor, 0, List.of());
    }

    private static long[] ideal(long amountMinor, List<CampaignOffer> chosen) {
        long totalScore = chosen.stream().mapToLong(CampaignOffer::score).sum();
        long[] ideal = new long[chosen.size()];
        for (int i = 0; i < chosen.size(); i++) {
            ideal[i] = Math.multiplyExact(amountMinor, (long) chosen.get(i).score()) / totalScore;
        }
        return ideal;
    }

    private static Proposal fill(long amountMinor, RiskProfileType profile, List<CampaignOffer> chosen,
                                 long[] ideal) {
        int n = chosen.size();
        long[] shares = new long[n];
        long allocated = 0;
        for (int i = 0; i < n; i++) {
            shares[i] = ideal[i] / chosen.get(i).sharePriceMinor();
            allocated = Math.addExact(allocated, Math.multiplyExact(shares[i], chosen.get(i).sharePriceMinor()));
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            order.add(i);
        }
        long[] remainders = new long[n];
        for (int i = 0; i < n; i++) {
            remainders[i] = ideal[i] - shares[i] * chosen.get(i).sharePriceMinor();
        }
        order.sort(Comparator.<Integer>comparingLong(i -> remainders[i]).reversed()
                .thenComparing(i -> chosen.get(i), BY_SCORE));
        boolean added = true;
        while (added) {
            added = false;
            for (int i : order) {
                long price = chosen.get(i).sharePriceMinor();
                if (amountMinor - allocated >= price) {
                    shares[i]++;
                    allocated += price;
                    added = true;
                }
            }
        }
        List<Allocation> allocations = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            allocations.add(new Allocation(chosen.get(i), shares[i],
                    Math.multiplyExact(shares[i], chosen.get(i).sharePriceMinor())));
        }
        return new Proposal(profile, amountMinor, allocated, List.copyOf(allocations));
    }
}
