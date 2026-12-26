package chnu.edu.scoring.domain;

import java.time.LocalDate;
import java.util.Objects;
import java.util.regex.Pattern;

public record ScoringInput(LocalDate foundedOn, long annualRevenueMinor, String industryCode, String regionCode,
                           int targetReturnBp, int returnCapBp) {

    private static final Pattern INDUSTRY = Pattern.compile("^[0-9]{2}(\\.[0-9]{1,2})?$");
    private static final Pattern REGION = Pattern.compile("^UA-[0-9]{2}$");

    public ScoringInput {
        Objects.requireNonNull(foundedOn, "foundedOn");
        if (annualRevenueMinor < 0) {
            throw new IllegalArgumentException("Revenue must not be negative");
        }
        if (industryCode == null || !INDUSTRY.matcher(industryCode).matches()) {
            throw new IllegalArgumentException("Invalid industry code " + industryCode);
        }
        if (regionCode == null || !REGION.matcher(regionCode).matches()) {
            throw new IllegalArgumentException("Invalid region code " + regionCode);
        }
        if (targetReturnBp < 0 || targetReturnBp > 10_000 || returnCapBp < 10_000 || returnCapBp > 50_000) {
            throw new IllegalArgumentException("Target return or return cap out of range");
        }
    }

    public BusinessProfile profile(RegionRisk risk) {
        return new BusinessProfile(foundedOn, annualRevenueMinor, industryCode, risk.adverseWeatherProbabilityBp(),
                risk.minedAreaShareBp(), risk.distanceToCombatZoneKm());
    }
}
