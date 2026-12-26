package chnu.edu.campaign;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CampaignApiIT {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestSupport.register(registry);
    }

    private static String forwardCampaign(String title, UUID verifier, int firstBp, int secondBp) {
        String deadline = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString();
        return """
                {"title": "%s", "contractType": "FORWARD", "targetAmountMinor": 1000000, "sharePriceMinor": 10000,
                 "fundingDeadline": "%s",
                 "terms": {"productUnit": "kg", "productQuantityMilli": 5000000, "discountBp": 1500},
                 "issuer": {"legalName": "ФГ Колос", "regionCode": "UA-77", "industryCode": "01.11",
                            "foundedOn": "2019-04-01"},
                 "stages": [{"title": "Посів", "trancheBp": %d, "verifierId": "%s"},
                            {"title": "Збір врожаю", "trancheBp": %d, "verifierId": "%s"}]}
                """.formatted(title, deadline, firstBp, verifier, secondBp, verifier);
    }

    @Test
    @DisplayName("SRS-FUN-01, SRS-FUN-02, SRS-FUN-03: an issuer creates a campaign, an admin opens it, investors see it")
    void campaignLifecycle() throws Exception {
        UUID issuer = UUID.randomUUID();
        UUID verifier = UUID.randomUUID();
        UUID admin = UUID.randomUUID();

        ResponseEntity<String> created = call(HttpMethod.POST, "/api/v1/campaigns", issuer, "issuer",
                forwardCampaign("Пшениця озима", verifier, 3000, 7000));
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        JsonNode campaign = JSON.readTree(created.getBody());
        String id = campaign.path("id").asString();
        assertThat(created.getHeaders().getLocation()).hasToString("/api/v1/campaigns/" + id);
        assertThat(campaign.path("status").asString()).isEqualTo("DRAFT");
        assertThat(campaign.path("terms").path("discountBp").asInt()).isEqualTo(1500);
        assertThat(campaign.path("issuer").path("legalName").asString()).isEqualTo("ФГ Колос");
        assertThat(campaign.path("issuer").path("regionCode").asString()).isEqualTo("UA-77");
        assertThat(campaign.path("stages")).hasSize(2);
        assertThat(campaign.path("stages").get(1).path("seq").asInt()).isEqualTo(2);
        assertThat(campaign.path("stages").get(1).path("status").asString()).isEqualTo("PENDING");

        assertThat(call(HttpMethod.GET, "/api/v1/campaigns/" + id, UUID.randomUUID(), "investor", null)
                .getStatusCode().value()).isEqualTo(404);
        assertThat(ids(call(HttpMethod.GET, "/api/v1/campaigns", UUID.randomUUID(), "investor", null)))
                .doesNotContain(id);
        assertThat(ids(call(HttpMethod.GET, "/api/v1/campaigns?status=DRAFT", issuer, "issuer", null)))
                .contains(id);

        ResponseEntity<String> opened = call(HttpMethod.POST, "/api/v1/campaigns/" + id + "/transitions", admin,
                "admin", "{\"targetStatus\": \"FUNDRAISING\", \"reason\": \"модерацію пройдено\"}");
        assertThat(opened.getStatusCode().value()).isEqualTo(200);
        assertThat(JSON.readTree(opened.getBody()).path("to").asString()).isEqualTo("FUNDRAISING");
        assertThat(ids(call(HttpMethod.GET, "/api/v1/campaigns?status=FUNDRAISING", UUID.randomUUID(), "investor",
                null))).contains(id);
        assertThat(call(HttpMethod.POST, "/api/v1/campaigns/" + id + "/transitions", admin, "admin",
                "{\"targetStatus\": \"COMPLETED\"}").getStatusCode().value()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM campaign_transitions WHERE campaign_id = ?::uuid"
                + " AND actor_id = ?", Integer.class, id, admin)).isEqualTo(1);

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token(UUID.randomUUID(), "investor"));
        headers.set("Idempotency-Key", "lifecycle-key-0000001");
        headers.setContentType(MediaType.APPLICATION_JSON);
        assertThat(rest.exchange("/api/v1/campaigns/" + id + "/investments", HttpMethod.POST,
                new HttpEntity<>("{\"amountMinor\": 200000}", headers), String.class).getStatusCode().value())
                .isEqualTo(201);
        assertThat(JSON.readTree(call(HttpMethod.GET, "/api/v1/campaigns/" + id, UUID.randomUUID(), "investor",
                null).getBody()).path("raisedMinor").asLong()).isEqualTo(200000);
    }

    @Test
    @DisplayName("SRS-FUN-12: the issuer submits a stage in escrow and the assigned verifier approves it")
    void stageSubmission() throws Exception {
        UUID issuer = UUID.randomUUID();
        UUID verifier = UUID.randomUUID();
        UUID admin = UUID.randomUUID();
        JsonNode campaign = JSON.readTree(call(HttpMethod.POST, "/api/v1/campaigns", issuer, "issuer",
                forwardCampaign("Теплиця", verifier, 5000, 5000)).getBody());
        String id = campaign.path("id").asString();
        String stage = campaign.path("stages").get(0).path("id").asString();
        String submission = "/api/v1/campaigns/" + id + "/stages/" + stage + "/submission";

        assertThat(call(HttpMethod.PUT, submission, issuer, "issuer", null).getStatusCode().value()).isEqualTo(409);
        call(HttpMethod.POST, "/api/v1/campaigns/" + id + "/transitions", admin, "admin",
                "{\"targetStatus\": \"FUNDRAISING\"}");
        call(HttpMethod.POST, "/api/v1/campaigns/" + id + "/transitions", admin, "admin",
                "{\"targetStatus\": \"ESCROW\"}");

        assertThat(call(HttpMethod.PUT, submission, UUID.randomUUID(), "issuer", null).getStatusCode().value())
                .isEqualTo(404);
        ResponseEntity<String> submitted = call(HttpMethod.PUT, submission, issuer, "issuer", null);
        assertThat(submitted.getStatusCode().value()).isEqualTo(200);
        assertThat(JSON.readTree(submitted.getBody()).path("status").asString()).isEqualTo("SUBMITTED");
        assertThat(call(HttpMethod.PUT, submission, issuer, "issuer", null).getStatusCode().value()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT submitted_at IS NOT NULL FROM work_stages WHERE id = ?::uuid",
                Boolean.class, stage)).isTrue();

        assertThat(call(HttpMethod.PUT, "/api/v1/campaigns/" + id + "/stages/" + stage + "/decision", verifier,
                "verifier", "{\"decision\": \"APPROVED\"}").getStatusCode().value()).isEqualTo(200);
        assertThat(call(HttpMethod.PUT, submission, issuer, "issuer", null).getStatusCode().value()).isEqualTo(409);
        assertThat(JSON.readTree(call(HttpMethod.GET, "/api/v1/campaigns/" + id, verifier, "verifier", null)
                .getBody()).path("status").asString()).isEqualTo("STAGES_IN_PROGRESS");
    }

    @Test
    @DisplayName("SRS-FUN-01, SRS-NFR-SEC-05: invalid campaign plans are rejected with 400 or 422")
    void rejectsInvalidPlans() {
        UUID issuer = UUID.randomUUID();
        UUID verifier = UUID.randomUUID();

        assertProblem(call(HttpMethod.POST, "/api/v1/campaigns", issuer, "issuer",
                forwardCampaign("Сума траншів", verifier, 3000, 6000)), 422, "tranches-not-full");
        assertProblem(call(HttpMethod.POST, "/api/v1/campaigns", issuer, "issuer",
                forwardCampaign("Сам собі верифікатор", issuer, 3000, 7000)), 422, "issuer-as-verifier");
        assertProblem(call(HttpMethod.POST, "/api/v1/campaigns", issuer, "issuer",
                forwardCampaign("Умови", verifier, 3000, 7000).replace("\"discountBp\": 1500",
                        "\"discountBp\": 1500, \"returnCapBp\": 15000")), 422, "invalid-terms");
        assertProblem(call(HttpMethod.POST, "/api/v1/campaigns", issuer, "issuer",
                forwardCampaign("Кратність", verifier, 3000, 7000).replace("\"targetAmountMinor\": 1000000",
                        "\"targetAmountMinor\": 1000001")), 422, "target-not-multiple");
        assertThat(call(HttpMethod.POST, "/api/v1/campaigns", issuer, "issuer",
                forwardCampaign("Статус", verifier, 3000, 7000).replace("\"title\"", "\"status\": \"FUNDRAISING\","
                        + " \"title\"")).getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.POST, "/api/v1/campaigns", issuer, "issuer",
                forwardCampaign("Регіон", verifier, 3000, 7000).replace("UA-77", "Kyiv")).getStatusCode().value())
                .isEqualTo(400);
    }

    @Test
    @DisplayName("SRS-FUN-01: campaigns are listed newest first with a cursor")
    void paginatesCampaigns() throws Exception {
        UUID issuer = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            call(HttpMethod.POST, "/api/v1/campaigns", issuer, "issuer",
                    forwardCampaign("Сторінка " + i, UUID.randomUUID(), 5000, 5000));
        }

        JsonNode first = JSON.readTree(call(HttpMethod.GET, "/api/v1/campaigns?status=DRAFT&limit=2", issuer,
                "issuer", null).getBody());
        JsonNode second = JSON.readTree(call(HttpMethod.GET, "/api/v1/campaigns?status=DRAFT&limit=2&cursor="
                + first.path("nextCursor").asString(), issuer, "issuer", null).getBody());

        assertThat(first.path("items")).hasSize(2);
        assertThat(first.path("items").get(0).path("title").asString()).isEqualTo("Сторінка 2");
        assertThat(second.path("items").get(0).path("title").asString()).isEqualTo("Сторінка 0");
    }

    private List<String> ids(ResponseEntity<String> response) throws IOException {
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return JSON.readTree(response.getBody()).path("items").findValuesAsString("id");
    }

    private static void assertProblem(ResponseEntity<String> response, int status, String slug) {
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getBody()).contains("/problems/" + slug);
    }

    private ResponseEntity<String> call(HttpMethod method, String path, UUID subject, String role, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token(subject, role));
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        ResponseEntity<String> response = rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
        Map<String, List<String>> responseHeaders = new HashMap<>();
        response.getHeaders().forEach(responseHeaders::put);
        String contractPath = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        OpenApiContract.assertResponseMatches(Request.Method.valueOf(method.name()), contractPath,
                response.getStatusCode().value(), response.getHeaders().getContentType() == null ? null
                        : response.getHeaders().getContentType().toString(), response.getBody(), responseHeaders);
        return response;
    }
}
