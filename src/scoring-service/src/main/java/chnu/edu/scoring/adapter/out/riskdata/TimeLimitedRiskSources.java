package chnu.edu.scoring.adapter.out.riskdata;

import chnu.edu.scoring.application.RiskDataUnavailableException;
import chnu.edu.scoring.application.port.HazardRiskSource;
import chnu.edu.scoring.application.port.WeatherRiskSource;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

public class TimeLimitedRiskSources implements WeatherRiskSource, HazardRiskSource, AutoCloseable {

    private final FixtureRiskData fixtures;
    private final Duration timeout;
    private final Duration latency;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public TimeLimitedRiskSources(FixtureRiskData fixtures, Duration timeout, Duration latency) {
        this.fixtures = fixtures;
        this.timeout = timeout;
        this.latency = latency;
    }

    @Override
    public int adverseWeatherProbabilityBp(String regionCode) {
        return call("weather", () -> entry(regionCode).adverseWeatherProbabilityBp());
    }

    @Override
    public Hazard hazard(String regionCode) {
        return call("hazard", () -> {
            FixtureRiskData.RegionEntry entry = entry(regionCode);
            return new Hazard(entry.minedAreaShareBp(), entry.distanceToCombatZoneKm());
        });
    }

    private FixtureRiskData.RegionEntry entry(String regionCode) {
        if (!latency.isZero()) {
            try {
                Thread.sleep(latency);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        return fixtures.region(regionCode)
                .orElseThrow(() -> new IllegalStateException("No risk data for region " + regionCode));
    }

    private <T> T call(String source, Supplier<T> request) {
        CompletableFuture<T> future = CompletableFuture.supplyAsync(request, executor);
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new RiskDataUnavailableException(source + " risk data timed out after " + timeout, e);
        } catch (ExecutionException e) {
            throw new RiskDataUnavailableException(source + " risk data unavailable", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RiskDataUnavailableException(source + " risk data request interrupted", e);
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
