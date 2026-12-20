package chnu.edu.common.money;

/**
 * Грошова сума в мінімальних одиницях валюти (копійках), SRS-NFR-DATA-01.
 *
 * <p>Сума може бути від'ємною: від'ємне значення відповідає кредитовій проводці.
 * Усі арифметичні операції виконуються через {@code Math.*Exact}, тому переповнення
 * {@code long} призводить до {@link ArithmeticException}, а не до мовчазного обрізання.
 */
public record Money(long amountMinor) implements Comparable<Money> {

    public static final Money ZERO = new Money(0);

    public static Money ofMinor(long amountMinor) {
        return amountMinor == 0 ? ZERO : new Money(amountMinor);
    }

    public Money plus(Money other) {
        return ofMinor(Math.addExact(amountMinor, other.amountMinor));
    }

    public Money minus(Money other) {
        return ofMinor(Math.subtractExact(amountMinor, other.amountMinor));
    }

    public Money times(long multiplier) {
        return ofMinor(Math.multiplyExact(amountMinor, multiplier));
    }

    public Money negate() {
        return ofMinor(Math.negateExact(amountMinor));
    }

    public boolean isZero() {
        return amountMinor == 0;
    }

    public boolean isPositive() {
        return amountMinor > 0;
    }

    public boolean isNegative() {
        return amountMinor < 0;
    }

    public boolean isGreaterThanOrEqualTo(Money other) {
        return amountMinor >= other.amountMinor;
    }

    @Override
    public int compareTo(Money other) {
        return Long.compare(amountMinor, other.amountMinor);
    }
}
