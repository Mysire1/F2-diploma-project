package chnu.edu.notification.adapter.out.directory;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;

class KeycloakRecipientDirectoryTest {

    private static final UUID USER = UUID.fromString("0195f0a0-0000-7000-8000-000000000001");

    private final WireMockServer keycloak = new WireMockServer(WireMockConfiguration.options().dynamicPort());
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2027-02-20T10:00:00Z"));
    private KeycloakRecipientDirectory directory;

    @BeforeEach
    void setUp() {
        keycloak.start();
        keycloak.stubFor(post(urlEqualTo("/realms/crowdinvest/protocol/openid-connect/token"))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\": \"service-token\", \"expires_in\": 300, \"token_type\": \"Bearer\"}")));
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        directory = new KeycloakRecipientDirectory(keycloak.baseUrl() + "/admin/realms/crowdinvest",
                keycloak.baseUrl() + "/realms/crowdinvest/protocol/openid-connect/token", "notification-service",
                "secret", clock);
    }

    @AfterEach
    void tearDown() {
        keycloak.stop();
    }

    private void userReturns(int status, String body) {
        keycloak.stubFor(get(urlEqualTo("/admin/realms/crowdinvest/users/" + USER))
                .willReturn(aResponse().withStatus(status).withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }

    @Test
    @DisplayName("SRS-FUN-19: the recipient address is read from Keycloak with a service account token")
    void readsEmailFromKeycloak() {
        userReturns(200, "{\"id\": \"" + USER + "\", \"email\": \"investor@crowdinvest.local\", \"enabled\": true,"
                + " \"username\": \"investor\"}");

        assertThat(directory.email(USER)).contains("investor@crowdinvest.local");
        assertThat(directory.email(USER)).contains("investor@crowdinvest.local");

        keycloak.verify(1, postRequestedFor(urlEqualTo("/realms/crowdinvest/protocol/openid-connect/token"))
                .withRequestBody(equalTo("grant_type=client_credentials&client_id=notification-service"
                        + "&client_secret=secret")));
        keycloak.verify(2, getRequestedFor(urlEqualTo("/admin/realms/crowdinvest/users/" + USER))
                .withHeader("Authorization", equalTo("Bearer service-token")));
    }

    @Test
    @DisplayName("SRS-FUN-19: the service token is renewed 30 seconds before it expires")
    void renewsTokenBeforeExpiry() {
        userReturns(200, "{\"email\": \"investor@crowdinvest.local\", \"enabled\": true}");

        directory.email(USER);
        now.set(now.get().plus(Duration.ofSeconds(269)));
        directory.email(USER);
        now.set(now.get().plus(Duration.ofSeconds(2)));
        directory.email(USER);

        keycloak.verify(2, postRequestedFor(urlEqualTo("/realms/crowdinvest/protocol/openid-connect/token")));
    }

    @Test
    @DisplayName("SRS-FUN-19: an unknown, disabled or e-mail-less user has no recipient")
    void skipsUsersWithoutAddress() {
        userReturns(404, "{\"error\": \"User not found\"}");
        assertThat(directory.email(USER)).isEmpty();

        userReturns(200, "{\"email\": \"investor@crowdinvest.local\", \"enabled\": false}");
        assertThat(directory.email(USER)).isEmpty();

        userReturns(200, "{\"enabled\": true}");
        assertThat(directory.email(USER)).isEmpty();
    }

    @Test
    @DisplayName("SRS-FUN-19: a rejected token is dropped so that the retried event obtains a new one")
    void dropsRejectedToken() {
        userReturns(401, "{\"error\": \"HTTP 401 Unauthorized\"}");

        assertThatThrownBy(() -> directory.email(USER)).isInstanceOf(RestClientException.class);
        assertThatThrownBy(() -> directory.email(USER)).isInstanceOf(RestClientException.class);

        keycloak.verify(2, postRequestedFor(urlEqualTo("/realms/crowdinvest/protocol/openid-connect/token")));
    }
}
