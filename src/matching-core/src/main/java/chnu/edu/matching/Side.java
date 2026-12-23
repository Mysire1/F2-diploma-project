package chnu.edu.matching;

/** Сторона заявки: купівля або продаж. */
public enum Side {
    BUY,
    SELL;

    /** Повертає протилежну сторону. */
    public Side opposite() {
        return this == BUY ? SELL : BUY;
    }
}
