package chnu.edu.scoring.application.port;

public interface HazardRiskSource {

    record Hazard(int minedAreaShareBp, int distanceToCombatZoneKm) {
    }

    Hazard hazard(String regionCode);
}
