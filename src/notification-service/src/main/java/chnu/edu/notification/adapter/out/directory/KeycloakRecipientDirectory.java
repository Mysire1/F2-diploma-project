package chnu.edu.notification.adapter.out.directory;

import chnu.edu.notification.application.port.RecipientDirectory;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

public class KeycloakRecipientDirectory implements RecipientDirectory {

    static final Duration TIMEOUT = Duration.ofSeconds(2);
    static final Duration EXPIRY_MARGIN = Duration.ofSeconds(30);

    private final RestClient http;
    private final String usersUrl;
    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;
    private final Clock clock;

    private String accessToken;
    private Instant expiresAt = Instant.MIN;

    public KeycloakRecipientDirectory(String adminRealmUrl, String tokenUri, String clientId, String clientSecret,
                                      Clock clock) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build());
        factory.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder().requestFactory(factory).build();
        this.usersUrl = adminRealmUrl + "/users/{id}";
        this.tokenUri = tokenUri;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.clock = clock;
    }

    record TokenResponse(String access_token, long expires_in) {
    }

    record UserRepresentation(String id, String email, Boolean enabled) {
    }

    @Override
    public Optional<String> email(UUID userId) {
        UserRepresentation user;
        try {
            user = http.get().uri(usersUrl, userId)
                    .headers(headers -> headers.setBearerAuth(token()))
                    .retrieve()
                    .body(UserRepresentation.class);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
                return Optional.empty();
            }
            if (e.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
                invalidate();
            }
            throw e;
        }
        if (user == null || Boolean.FALSE.equals(user.enabled()) || user.email() == null || user.email().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(user.email());
    }

    private synchronized String token() {
        Instant now = clock.instant();
        if (accessToken != null && now.isBefore(expiresAt)) {
            return accessToken;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        TokenResponse response = http.post().uri(tokenUri)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(TokenResponse.class);
        if (response == null || response.access_token() == null) {
            throw new IllegalStateException("Keycloak returned no access token");
        }
        accessToken = response.access_token();
        expiresAt = now.plusSeconds(response.expires_in()).minus(EXPIRY_MARGIN);
        return accessToken;
    }

    private synchronized void invalidate() {
        accessToken = null;
        expiresAt = Instant.MIN;
    }
}
