package chnu.edu.common.id;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.UUID;

/**
 * Ідентифікатори UUID версії 5 (RFC 9562, розділ 5.5): SHA-1 від простору імен та імені.
 *
 * <p>Однакові простір імен і ім'я завжди дають однаковий UUID. Використовується там, де ідентифікатор
 * має бути відтворюваним: {@code orderId := UUIDv5(sub, Idempotency-Key)} (UC-02, крок 3) і ідентифікатори
 * угод рушія, що обчислюються з послідовності команд.
 */
public final class UuidV5 {

    private UuidV5() {
    }

    public static UUID from(UUID namespace, String name) {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(name, "name");

        MessageDigest sha1 = sha1();
        sha1.update(ByteBuffer.allocate(16)
                .putLong(namespace.getMostSignificantBits())
                .putLong(namespace.getLeastSignificantBits())
                .array());
        byte[] hash = sha1.digest(name.getBytes(StandardCharsets.UTF_8));

        hash[6] = (byte) ((hash[6] & 0x0F) | 0x50);
        hash[8] = (byte) ((hash[8] & 0x3F) | 0x80);

        ByteBuffer buffer = ByteBuffer.wrap(hash, 0, 16);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private static MessageDigest sha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is required by every Java SE implementation", e);
        }
    }
}
