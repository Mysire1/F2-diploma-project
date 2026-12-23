package chnu.edu.matching.service.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import chnu.edu.matching.OrderStatus;
import chnu.edu.matching.OrderType;
import chnu.edu.matching.Side;
import chnu.edu.matching.service.OpenApiContract;
import chnu.edu.matching.service.application.order.DependencyUnavailableException;
import chnu.edu.matching.service.application.order.InsufficientFundsException;
import chnu.edu.matching.service.application.order.OrderNotActiveException;
import chnu.edu.matching.service.application.order.OrderNotFoundException;
import chnu.edu.matching.service.application.order.OrderService;
import chnu.edu.matching.service.application.order.OrderView;
import chnu.edu.matching.service.application.order.PlaceOrderInput;
import chnu.edu.matching.service.config.MatchingProperties;
import chnu.edu.matching.service.config.RealmRolesConverter;
import chnu.edu.matching.service.config.SecurityConfiguration;
import com.atlassian.oai.validator.model.Request;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** API-REQ-05/06: безпека (SRS-NFR-SEC-02), валідація (SRS-NFR-SEC-05) і відповідність контракту. */
@WebMvcTest(OrderController.class)
@Import({SecurityConfiguration.class, ProblemResponses.class, ApiExceptionHandler.class})
@EnableConfigurationProperties(MatchingProperties.class)
class OrderControllerTest {

    private static final UUID INVESTOR = UUID.fromString("0190a6f2-aaaa-7000-8000-000000000001");
    private static final UUID INSTRUMENT = UUID.fromString("0190a6f2-1111-7000-8000-000000000001");
    private static final UUID ORDER = UUID.fromString("0190a6f2-9999-7000-8000-000000000001");
    private static final String ORDERS = "/api/v1/instruments/" + INSTRUMENT + "/orders";
    private static final String KEY = "key-0001-aaaa-bbbb";
    private static final String LIMIT_BUY = "{\"side\":\"BUY\",\"type\":\"LIMIT\",\"priceMinor\":52000,\"quantity\":10}";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private OrderService orders;

    private static RequestPostProcessor as(String role) {
        Jwt token = Jwt.withTokenValue("t").header("alg", "RS256").subject(INVESTOR.toString())
                .claim("realm_access", Map.of("roles", List.of(role))).build();
        return jwt().jwt(token).authorities(new RealmRolesConverter().convert(token));
    }

    private static MockHttpServletRequestBuilder placeRequest(String body) {
        return post(ORDERS).contentType(MediaType.APPLICATION_JSON).header("Idempotency-Key", KEY).content(body);
    }

    private MockHttpServletResponse perform(RequestBuilder request, Request.Method method, String path,
                                            int expectedStatus) throws Exception {
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        Map<String, List<String>> headers = new HashMap<>();
        response.getHeaderNames().forEach(name -> headers.put(name, response.getHeaders(name)));
        OpenApiContract.assertResponseMatches(method, path, response.getStatus(), response.getContentType(),
                response.getContentAsString(), headers);
        return response;
    }

    private static OrderView view(OrderStatus status, long remaining) {
        return new OrderView(ORDER, INSTRUMENT, Side.BUY, OrderType.LIMIT, 52_000L, 10, remaining, status,
                Instant.parse("2027-01-15T10:00:00Z"));
    }

    @Test
    @DisplayName("SRS-FUN-14: investor places an order and gets 202 with Order; owner is taken from sub")
    void placeOrder() throws Exception {
        when(orders.place(any())).thenReturn(view(OrderStatus.NEW, 10));

        perform(placeRequest(LIMIT_BUY).with(as("investor")), Request.Method.POST, ORDERS, 202);

        verify(orders).place(new PlaceOrderInput(INVESTOR, INSTRUMENT, KEY, Side.BUY, OrderType.LIMIT, 52_000L, 10));
    }

    @Test
    @DisplayName("SRS-FUN-20, SRS-NFR-SEC-01: request without a token is rejected with 401")
    void unauthenticated() throws Exception {
        MockHttpServletResponse response = perform(placeRequest(LIMIT_BUY), Request.Method.POST, ORDERS, 401);

        assertThat(response.getHeader("WWW-Authenticate")).startsWith("Bearer");
        verify(orders, never()).place(any());
    }

    @Test
    @DisplayName("SRS-NFR-SEC-02: roles other than investor get 403 on place and cancel")
    void forbiddenForOtherRoles() throws Exception {
        for (String role : List.of("issuer", "verifier", "admin", "service")) {
            perform(placeRequest(LIMIT_BUY).with(as(role)), Request.Method.POST, ORDERS, 403);
            perform(delete(ORDERS + "/" + ORDER).with(as(role)), Request.Method.DELETE, ORDERS + "/" + ORDER, 403);
        }
        verify(orders, never()).place(any());
    }

    @Test
    @DisplayName("SRS-NFR-SEC-05: invalid body, unknown field, bad key or missing key gives 400 Problem Details")
    void validation() throws Exception {
        for (String body : List.of(
                "{\"side\":\"BUY\",\"type\":\"LIMIT\",\"priceMinor\":52000,\"quantity\":0}",
                "{\"side\":\"BUY\",\"type\":\"LIMIT\",\"priceMinor\":52000,\"quantity\":1000001}",
                "{\"side\":\"BUY\",\"type\":\"LIMIT\",\"priceMinor\":52000,\"quantity\":1,\"ownerId\":\"x\"}",
                "{\"side\":\"HOLD\",\"type\":\"LIMIT\",\"priceMinor\":1,\"quantity\":1}",
                "not json")) {
            perform(placeRequest(body).with(as("investor")), Request.Method.POST, ORDERS, 400);
        }
        MockHttpServletResponse badKey = perform(post(ORDERS).contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", "short").content(LIMIT_BUY).with(as("investor")),
                Request.Method.POST, ORDERS, 400);
        assertThat(badKey.getContentAsString()).contains("Idempotency-Key");
        perform(post(ORDERS).contentType(MediaType.APPLICATION_JSON).content(LIMIT_BUY).with(as("investor")),
                Request.Method.POST, ORDERS, 400);
        verify(orders, never()).place(any());
    }

    @Test
    @DisplayName("AF-02A, EF-02A: 422 on insufficient funds, 503 with Retry-After when Ledger is unavailable")
    void ledgerOutcomes() throws Exception {
        doThrow(new InsufficientFundsException("x")).when(orders).place(any());
        MockHttpServletResponse insufficient = perform(placeRequest(LIMIT_BUY).with(as("investor")),
                Request.Method.POST, ORDERS, 422);
        assertThat(insufficient.getContentType()).isEqualTo("application/problem+json");
        assertThat(insufficient.getContentAsString()).contains("/problems/insufficient-funds");

        doThrow(new DependencyUnavailableException("x", true, null)).when(orders).place(any());
        MockHttpServletResponse unavailable = perform(placeRequest(LIMIT_BUY).with(as("investor"))
                        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"),
                Request.Method.POST, ORDERS, 503);
        assertThat(unavailable.getHeader("Retry-After")).isEqualTo("5");
        assertThat(unavailable.getContentAsString()).contains("\"traceId\":\"4bf92f3577b34da6a3ce929d0e0e4736\"")
                .doesNotContain("Exception");
    }

    @Test
    @DisplayName("SRS-FUN-16: cancel returns 200 with CANCELLED, 404 for foreign or unknown, 409 for inactive")
    void cancel() throws Exception {
        String path = ORDERS + "/" + ORDER;
        when(orders.cancel(INVESTOR, INSTRUMENT, ORDER)).thenReturn(view(OrderStatus.CANCELLED, 0));
        MockHttpServletResponse cancelled = perform(delete(path).with(as("investor")), Request.Method.DELETE, path, 200);
        assertThat(cancelled.getContentAsString()).contains("\"status\":\"CANCELLED\"", "\"remainingQuantity\":0");

        doThrow(new OrderNotFoundException("x")).when(orders).cancel(eq(INVESTOR), eq(INSTRUMENT), eq(ORDER));
        perform(delete(path).with(as("investor")), Request.Method.DELETE, path, 404);

        doThrow(new OrderNotActiveException("x")).when(orders).cancel(eq(INVESTOR), eq(INSTRUMENT), eq(ORDER));
        perform(delete(path).with(as("investor")), Request.Method.DELETE, path, 409);
    }

    @Test
    @DisplayName("SRS-NFR-SEC-05: malformed path id gives 400 and unexpected errors give 500 without details")
    void malformedPathAndInternalError() throws Exception {
        perform(delete(ORDERS + "/not-a-uuid").with(as("investor")), Request.Method.DELETE, ORDERS + "/not-a-uuid",
                400);

        doThrow(new IllegalStateException("database password=secret")).when(orders).place(any());
        MockHttpServletResponse internal = perform(placeRequest(LIMIT_BUY).with(as("investor")), Request.Method.POST,
                ORDERS, 500);
        assertThat(internal.getContentAsString()).doesNotContain("secret", "IllegalStateException");
    }
}
