package chnu.edu.scoring.domain;

public record RegionRisk(int adverseWeatherProbabilityBp, int minedAreaShareBp, int distanceToCombatZoneKm) {

    public RegionRisk {
        if (adverseWeatherProbabilityBp < 0 || adverseWeatherProbabilityBp > 10_000
                || minedAreaShareBp < 0 || minedAreaShareBp > 10_000 || distanceToCombatZoneKm < 0) {
            throw new IllegalArgumentException("Region risk values out of range");
        }
    }
}
