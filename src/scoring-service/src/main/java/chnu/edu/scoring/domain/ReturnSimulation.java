package chnu.edu.scoring.domain;

import java.util.Arrays;
import java.util.Objects;
import java.util.SplittableRandom;

public final class ReturnSimulation {

    public static final int DEFAULT_SCENARIOS = 10_000;

    public record Parameters(
            int targetReturnBp,
            int returnCapBp,
            int volumeVolatilityBp,
            int priceVolatilityBp,
            int defaultProbabilityBp,
            int recoveryRateBp) {

        public Parameters {
            if (returnCapBp < 10_000 || volumeVolatilityBp < 0 || priceVolatilityBp < 0
                    || defaultProbabilityBp < 0 || defaultProbabilityBp > 10_000
                    || recoveryRateBp < 0 || recoveryRateBp > 10_000) {
                throw new IllegalArgumentException("Invalid simulation parameters");
            }
        }
    }

    public record Result(int scenarios, int expectedReturnBp, int lossProbabilityBp, int valueAtRisk95Bp) {
    }

    private ReturnSimulation() {
    }

    public static Result simulate(Parameters parameters, int scenarios, long seed) {
        Objects.requireNonNull(parameters, "parameters");
        if (scenarios <= 0) {
            throw new IllegalArgumentException("scenarios must be positive");
        }
        SplittableRandom random = new SplittableRandom(seed);
        double target = 1 + parameters.targetReturnBp() / 10_000.0;
        double cap = parameters.returnCapBp() / 10_000.0;
        double volumeSigma = parameters.volumeVolatilityBp() / 10_000.0;
        double priceSigma = parameters.priceVolatilityBp() / 10_000.0;
        double defaultProbability = parameters.defaultProbabilityBp() / 10_000.0;
        double recovery = parameters.recoveryRateBp() / 10_000.0;

        double[] returns = new double[scenarios];
        double sum = 0;
        int losses = 0;
        for (int i = 0; i < scenarios; i++) {
            double multiple;
            if (random.nextDouble() < defaultProbability) {
                multiple = recovery;
            } else {
                double volume = Math.max(0, 1 + volumeSigma * random.nextGaussian());
                double price = Math.max(0, 1 + priceSigma * random.nextGaussian());
                multiple = Math.min(cap, target * volume * price);
            }
            double scenarioReturn = multiple - 1;
            returns[i] = scenarioReturn;
            sum += scenarioReturn;
            if (scenarioReturn < 0) {
                losses++;
            }
        }
        Arrays.sort(returns);
        double fifthPercentile = returns[(int) Math.floor(0.05 * (scenarios - 1))];
        return new Result(scenarios, toBp(sum / scenarios), (int) ((long) losses * 10_000 / scenarios),
                toBp(Math.max(0, -fifthPercentile)));
    }

    private static int toBp(double value) {
        return (int) Math.round(value * 10_000);
    }
}
