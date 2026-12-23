package chnu.edu.scoring.domain;

import java.util.Arrays;
import java.util.Objects;
import java.util.SplittableRandom;

/**
 * Моделювання дохідності кампанії методом Монте-Карло (SRS-FUN-07, 2.6.7).
 *
 * <p>У кожному сценарії обсяг продукції й ціна реалізації — незалежні нормальні величини з математичними
 * сподіваннями 1 (відносно плану) і стандартними відхиленнями {@code volumeVolatilityBp},
 * {@code priceVolatilityBp}, обмежені знизу нулем. Множник повернення
 * {@code M = (1 + targetReturn) × обсяг × ціна}, обмежений зверху {@code returnCapBp}; з імовірністю
 * невиконання контракту (з рейтингу) інвестор отримує лише {@code recoveryRateBp} вкладеної суми.
 * Дохідність сценарію — {@code M − 1}. Генератор {@link SplittableRandom} з фіксованим seed робить результат
 * відтворюваним. Обчислення не стосуються грошових сум, тому використовують {@code double}; результати
 * округлюються до базисних пунктів.
 */
public final class ReturnSimulation {

    public static final int DEFAULT_SCENARIOS = 10_000;

    /** Параметри контракту і ризику; частки й волатильності — у базисних пунктах. */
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

    /**
     * Результат: очікувана дохідність, імовірність збитку і Value at Risk з довірчим рівнем 95 %
     * (втрата 5-го перцентиля дохідності; 0, якщо 5-й перцентиль не від'ємний), усе в базисних пунктах.
     */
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
