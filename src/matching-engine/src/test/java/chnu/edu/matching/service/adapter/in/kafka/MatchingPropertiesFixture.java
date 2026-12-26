package chnu.edu.matching.service.adapter.in.kafka;

import chnu.edu.matching.service.config.MatchingProperties;
import java.time.Duration;

final class MatchingPropertiesFixture {

    private MatchingPropertiesFixture() {
    }

    static MatchingProperties properties() {
        return new MatchingProperties(
                new MatchingProperties.Topics("orders.commands", "orders.commands.dlq", "matching.events", 3, (short) 1),
                new MatchingProperties.Snapshot(1000, Duration.ofSeconds(30), 3),
                Duration.ofHours(24),
                new MatchingProperties.Release("matching-engine-reservation-release"),
                new MatchingProperties.Ledger("http://localhost:8080", Duration.ofSeconds(1), "ledger"),
                new MatchingProperties.Api(Duration.ofSeconds(2), 5),
                new MatchingProperties.Security("http://localhost/realms/crowdinvest", "matching-engine", null,
                        "https://app.crowdinvest.local",
                        "http://localhost/realms/crowdinvest/protocol/openid-connect/certs"));
    }
}
