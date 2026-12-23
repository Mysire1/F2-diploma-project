package chnu.edu.common.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class UuidV5Test {

    /** Простір імен DNS з RFC 9562, розділ 6.6. */
    private static final UUID NAMESPACE_DNS = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");

    @Test
    void matchesRfc9562TestVector() {
        // RFC 9562, Appendix A.4: UUIDv5 for name "www.example.com" in the DNS namespace.
        assertThat(UuidV5.from(NAMESPACE_DNS, "www.example.com"))
                .isEqualTo(UUID.fromString("2ed6657d-e927-568b-95e1-2665a8aea6a2"));
    }

    @Test
    void isDeterministicAndVersion5() {
        UUID owner = UUID.fromString("0190a6f2-0000-7000-8000-000000000001");

        UUID first = UuidV5.from(owner, "key-0001-aaaa-bbbb");
        UUID second = UuidV5.from(owner, "key-0001-aaaa-bbbb");

        assertThat(first).isEqualTo(second);
        assertThat(first.version()).isEqualTo(5);
        assertThat(first.variant()).isEqualTo(2);
    }

    @Test
    void differsForDifferentNameOrNamespace() {
        UUID a = UUID.fromString("0190a6f2-0000-7000-8000-000000000001");
        UUID b = UUID.fromString("0190a6f2-0000-7000-8000-000000000002");

        assertThat(UuidV5.from(a, "x")).isNotEqualTo(UuidV5.from(a, "y"));
        assertThat(UuidV5.from(a, "x")).isNotEqualTo(UuidV5.from(b, "x"));
    }

    @Test
    void rejectsNullArguments() {
        assertThatThrownBy(() -> UuidV5.from(null, "x")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> UuidV5.from(NAMESPACE_DNS, null)).isInstanceOf(NullPointerException.class);
    }
}
