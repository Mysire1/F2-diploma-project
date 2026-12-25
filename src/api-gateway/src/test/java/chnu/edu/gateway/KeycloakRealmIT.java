package chnu.edu.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KeycloakRealmIT {

    static final String DEMO_PASSWORD = "demo-password-for-tests";
    static final String INVESTOR_ID = "0195f0a0-0000-7000-8000-000000000001";
    static final String REDIRECT_URI = "http://localhost:5173/callback";
    static final String SERVICE_SECRET = "matching-secret-for-tests";
    static final String ADMIN_PASSWORD = "bootstrap-admin-for-tests";

    static final GenericContainer<?> KEYCLOAK = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.4")
            .withExposedPorts(8080)
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", ADMIN_PASSWORD)
            .withEnv("DEMO_USER_PASSWORD", DEMO_PASSWORD)
            .withEnv("MATCHING_CLIENT_SECRET", SERVICE_SECRET)
            .withEnv("PORTFOLIO_CLIENT_SECRET", "portfolio-secret-for-tests")
            .withEnv("DISTRIBUTION_CLIENT_SECRET", "distribution-secret-for-tests")
            .withEnv("NOTIFICATION_CLIENT_SECRET", "notification-secret-for-tests")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of(System.getProperty("keycloak.realm"))),
                    "/opt/keycloak/data/import/realm-export.json")
            .withCommand("start-dev", "--import-realm")
            .waitingFor(Wait.forHttp("/realms/crowdinvest/.well-known/openid-configuration")
                    .withStartupTimeout(Duration.ofMinutes(3)));

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern FORM_ACTION = Pattern.compile("<form[^>]*id=\"kc-form-login\"[^>]*action=\"([^\"]+)\"");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(5)).build();

    static {
        KEYCLOAK.start();
    }

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestSupport.registerBackends(registry);
        registry.add("gateway.security.issuer", KeycloakRealmIT::issuer);
        registry.add("gateway.security.audience", () -> "api-gateway");
        registry.add("gateway.security.public-key-location", () -> "");
    }

    @BeforeEach
    void stubBackend() {
        TestSupport.BACKEND.resetAll();
        TestSupport.BACKEND.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("{\"items\": []}")));
    }

    static String issuer() {
        return "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080) + "/realms/crowdinvest";
    }

    private static String endpoint(String name) {
        return issuer() + "/protocol/openid-connect/" + name;
    }

    private static HttpResponse<String> postForm(String url, Map<String, String> form, String cookie)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(encode(form)));
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String encode(Map<String, String> form) {
        return form.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static JsonNode claims(String jwt, int part) throws IOException {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[part]));
    }

    record Login(int status, String location, String body, String verifier) {
    }

    private static Login login(String username, String password) throws Exception {
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        String challenge = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(sha256(verifier.getBytes(StandardCharsets.US_ASCII)));
        Map<String, String> query = new LinkedHashMap<>();
        query.put("client_id", "web-ui");
        query.put("response_type", "code");
        query.put("redirect_uri", REDIRECT_URI);
        query.put("scope", "openid");
        query.put("state", "state-1");
        query.put("code_challenge", challenge);
        query.put("code_challenge_method", "S256");
        HttpResponse<String> page = HTTP.send(HttpRequest.newBuilder(URI.create(endpoint("auth") + "?" + encode(query)))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        String cookie = page.headers().allValues("Set-Cookie").stream()
                .map(header -> header.split(";", 2)[0]).collect(Collectors.joining("; "));
        Matcher action = FORM_ACTION.matcher(page.body());
        assertThat(action.find()).as("login form").isTrue();
        HttpResponse<String> result = postForm(action.group(1).replace("&amp;", "&"),
                Map.of("username", username, "password", password, "credentialId", ""), cookie);
        return new Login(result.statusCode(), result.headers().firstValue("Location").orElse(""), result.body(),
                verifier);
    }

    private static JsonNode loginTokens(String username) throws Exception {
        Login login = login(username, DEMO_PASSWORD);
        assertThat(login.status()).isEqualTo(302);
        Matcher code = Pattern.compile("[?&]code=([^&]+)").matcher(login.location());
        assertThat(code.find()).as("authorization code in " + login.location()).isTrue();
        HttpResponse<String> tokens = postForm(endpoint("token"), Map.of(
                "grant_type", "authorization_code", "code", code.group(1), "redirect_uri", REDIRECT_URI,
                "client_id", "web-ui", "code_verifier", login.verifier()), null);
        assertThat(tokens.statusCode()).isEqualTo(200);
        return JSON.readTree(tokens.body());
    }

    private static byte[] sha256(byte[] input) throws NoSuchAlgorithmException {
        return MessageDigest.getInstance("SHA-256").digest(input);
    }

    private static List<String> roles(JsonNode claims) {
        return strings(claims.path("realm_access").path("roles"));
    }

    private static List<String> strings(JsonNode array) {
        return JSON.convertValue(array, JSON.getTypeFactory().constructCollectionType(List.class, String.class));
    }

    @Test
    @DisplayName("SRS-NFR-SEC-01: an investor signs in with Authorization Code + PKCE and gets a 5-minute RS256 token")
    void investorSignsInWithPkce() throws Exception {
        JsonNode tokens = loginTokens("investor");
        String accessToken = tokens.path("access_token").asText();
        JsonNode claims = claims(accessToken, 1);

        assertThat(claims(accessToken, 0).path("alg").asText()).isEqualTo("RS256");
        assertThat(claims.path("exp").asLong() - claims.path("iat").asLong()).isEqualTo(300);
        assertThat(claims.path("sub").asText()).isEqualTo(INVESTOR_ID);
        assertThat(roles(claims)).containsExactly("investor");
        assertThat(strings(claims.path("aud"))).contains("api-gateway", "campaign-service",
                "matching-engine", "scoring-service", "portfolio-service", "distribution-service");

        HttpResponse<String> routed = HTTP.send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/investments"))
                .header("Authorization", "Bearer " + accessToken).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(routed.statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("SRS-NFR-SEC-01: a reused refresh token is rejected and revokes the whole session")
    void rotatesRefreshTokens() throws Exception {
        String first = loginTokens("investor").path("refresh_token").asText();
        Map<String, String> refresh = Map.of("grant_type", "refresh_token", "client_id", "web-ui", "refresh_token", first);

        HttpResponse<String> rotated = postForm(endpoint("token"), refresh, null);
        assertThat(rotated.statusCode()).isEqualTo(200);
        String second = JSON.readTree(rotated.body()).path("refresh_token").asText();
        assertThat(second).isNotEqualTo(first);

        assertThat(postForm(endpoint("token"), refresh, null).statusCode()).isEqualTo(400);
        assertThat(postForm(endpoint("token"), Map.of("grant_type", "refresh_token", "client_id", "web-ui",
                "refresh_token", second), null).statusCode()).isEqualTo(400);
    }

    @Test
    @DisplayName("SRS-NFR-SEC-01: the Web UI client cannot use the password grant")
    void forbidsPasswordGrant() throws Exception {
        HttpResponse<String> response = postForm(endpoint("token"), Map.of("grant_type", "password",
                "client_id", "web-ui", "username", "investor", "password", DEMO_PASSWORD), null);

        assertThat(response.statusCode()).isIn(400, 401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"issuer", "verifier"})
    @DisplayName("SRS-FUN-20: issuer and verifier must configure TOTP before a token is issued")
    void requiresTotpForPrivilegedRoles(String username) throws Exception {
        Login login = login(username, DEMO_PASSWORD);

        assertThat(login.status()).isEqualTo(302);
        assertThat(login.location()).contains("required-action").contains("CONFIGURE_TOTP").doesNotContain("code=");
    }

    @Test
    @DisplayName("SRS-FUN-20: five wrong passwords lock the account temporarily")
    void detectsBruteForce() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(login("admin", "wrong-password-" + i).status()).isEqualTo(200);
        }

        Login locked = login("admin", DEMO_PASSWORD);

        assertThat(locked.status()).isEqualTo(200);
        assertThat(locked.location()).isEmpty();
    }

    @Test
    @DisplayName("SRS-NFR-SEC-01: a service signs in with client credentials and gets only the service role")
    void issuesServiceTokens() throws Exception {
        HttpResponse<String> response = postForm(endpoint("token"), Map.of("grant_type", "client_credentials",
                "client_id", "matching-engine", "client_secret", SERVICE_SECRET), null);
        JsonNode tokens = JSON.readTree(response.body());
        JsonNode claims = claims(tokens.path("access_token").asText(), 1);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(tokens.has("refresh_token")).isFalse();
        assertThat(claims.path("exp").asLong() - claims.path("iat").asLong()).isEqualTo(300);
        assertThat(claims.path("aud").asText()).isEqualTo("ledger-service");
        assertThat(roles(claims)).containsExactly("service");
    }

    @Test
    @DisplayName("SRS-FUN-19: Notification Service may read a user's e-mail but not change users")
    void notificationServiceReadsUsersOnly() throws Exception {
        HttpResponse<String> response = postForm(endpoint("token"), Map.of("grant_type", "client_credentials",
                "client_id", "notification-service", "client_secret", "notification-secret-for-tests"), null);
        String token = JSON.readTree(response.body()).path("access_token").asText();
        String user = issuer().replace("/realms/", "/admin/realms/") + "/users/" + INVESTOR_ID;

        HttpResponse<String> read = HTTP.send(HttpRequest.newBuilder(URI.create(user))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> delete = HTTP.send(HttpRequest.newBuilder(URI.create(user))
                .header("Authorization", "Bearer " + token).DELETE().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(read.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(read.body()).path("email").asText()).isEqualTo("investor@crowdinvest.local");
        assertThat(delete.statusCode()).isEqualTo(403);
    }

    @Test
    @DisplayName("SRS-FUN-20: passwords are stored as Argon2id with 7168 KiB memory and 5 iterations")
    void hashesPasswordsWithArgon2() throws Exception {
        HttpResponse<String> admin = postForm("http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080)
                        + "/realms/master/protocol/openid-connect/token",
                Map.of("grant_type", "password", "client_id", "admin-cli", "username", "admin",
                        "password", ADMIN_PASSWORD), null);
        String token = JSON.readTree(admin.body()).path("access_token").asText();
        String url = issuer().replace("/realms/", "/admin/realms/") + "/users/" + INVESTOR_ID + "/credentials";

        JsonNode credentials = JSON.readTree(HTTP.send(HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString()).body());
        JsonNode data = JSON.readTree(credentials.get(0).path("credentialData").asText());

        assertThat(data.path("algorithm").asText()).isEqualTo("argon2");
        assertThat(data.path("hashIterations").asInt()).isEqualTo(5);
        assertThat(data.path("additionalParameters").path("type").get(0).asText()).isEqualTo("id");
        assertThat(data.path("additionalParameters").path("memory").get(0).asText()).isEqualTo("7168");
    }
}
