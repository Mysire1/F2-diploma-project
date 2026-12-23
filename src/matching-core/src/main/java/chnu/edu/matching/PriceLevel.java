package chnu.edu.matching;

/** Рівень агрегованого стакану: ціна в копійках і сумарний невиконаний обсяг (API-WS-01). */
public record PriceLevel(long priceMinor, long quantity) {
}
