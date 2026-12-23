package chnu.edu.distribution.domain;

import java.util.UUID;

/**
 * Нарахована виплата (рядок {@code payouts}): {@code pay[i]} у копійках, залишок ділення {@code r[i]} для
 * аудиту округлення і ключ ідемпотентності виплати {@code distributionId + holderId}.
 */
public record Payout(UUID holderId, long amountMinor, long remainderNumerator, String idempotencyKey) {
}
