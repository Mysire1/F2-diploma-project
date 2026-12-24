package chnu.edu.scoring.adapter.out.riskdata;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.Resource;

public final class FixtureRiskData {

    public record RegionEntry(int adverseWeatherProbabilityBp, int minedAreaShareBp, int distanceToCombatZoneKm) {
    }

    private final Map<String, RegionEntry> regions;

    public FixtureRiskData(Resource resource, ObjectMapper objectMapper) {
        try (InputStream in = resource.getInputStream()) {
            this.regions = Map.copyOf(objectMapper.readValue(in, new TypeReference<Map<String, RegionEntry>>() {
            }));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read risk data fixtures " + resource, e);
        }
    }

    public Optional<RegionEntry> region(String regionCode) {
        return Optional.ofNullable(regions.get(regionCode));
    }
}
