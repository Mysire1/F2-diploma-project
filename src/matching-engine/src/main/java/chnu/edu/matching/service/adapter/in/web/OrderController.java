package chnu.edu.matching.service.adapter.in.web;

import chnu.edu.matching.service.application.order.OrderService;
import chnu.edu.matching.service.application.order.PlaceOrderInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Операції {@code placeOrder} (API-REQ-05) і {@code cancelOrder} (API-REQ-06) за {@code openapi.yaml}.
 * Власник заявки береться лише з claim {@code sub} (2.4.3).
 */
@RestController
@RequestMapping("/api/v1/instruments/{instrumentId}/orders")
public class OrderController {

    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    @PostMapping
    @PreAuthorize("hasRole('investor')")
    public ResponseEntity<OrderResponse> place(
            @PathVariable UUID instrumentId,
            @RequestHeader("Idempotency-Key") @Size(min = 16, max = 64) @Pattern(regexp = "^[A-Za-z0-9_-]+$")
            String idempotencyKey,
            @Valid @RequestBody PlaceOrderRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        PlaceOrderInput input = new PlaceOrderInput(owner(jwt), instrumentId, idempotencyKey, request.side(),
                request.type(), request.priceMinor(), request.quantity());
        return ResponseEntity.accepted().body(OrderResponse.of(orders.place(input)));
    }

    @DeleteMapping("/{orderId}")
    @PreAuthorize("hasRole('investor')")
    public OrderResponse cancel(@PathVariable UUID instrumentId, @PathVariable UUID orderId,
                                @AuthenticationPrincipal Jwt jwt) {
        return OrderResponse.of(orders.cancel(owner(jwt), instrumentId, orderId));
    }

    private static UUID owner(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
