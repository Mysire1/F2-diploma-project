package chnu.edu.matching.service.adapter.in.websocket;

import chnu.edu.matching.OrderStatus;
import chnu.edu.matching.RestingOrder;
import chnu.edu.matching.Side;
import chnu.edu.matching.event.EngineEvent;
import chnu.edu.matching.event.OrderCancelled;
import chnu.edu.matching.event.TradeExecuted;
import chnu.edu.matching.service.application.CommandOutcome;
import chnu.edu.matching.service.application.CommandProcessor;
import chnu.edu.matching.service.application.port.ProcessedCommandListener;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * Канал API-WS-01 {@code /ws/v1/instruments/{instrumentId}/executions}: під час підключення надсилає стан
 * активних заявок власника і агрегований стакан на 10 рівнів, далі — виконання лише власникам заявок і
 * оновлення стакану. Після спливу строку дії токена з'єднання закривається з кодом 4401.
 */
public class ExecutionsWebSocketHandler extends TextWebSocketHandler implements ProcessedCommandListener {

    static final CloseStatus TOKEN_EXPIRED = new CloseStatus(4401, "Token expired");
    private static final int DEPTH_LEVELS = 10;
    private static final Logger log = LoggerFactory.getLogger(ExecutionsWebSocketHandler.class);

    private record Client(WebSocketSession session, UUID ownerId) {
    }

    private final CommandProcessor processor;
    private final ObjectMapper objectMapper;
    private final Map<UUID, Set<Client>> clients = new ConcurrentHashMap<>();
    private final ScheduledExecutorService expiry = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("ws-token-expiry").daemon().factory());

    public ExecutionsWebSocketHandler(CommandProcessor processor, ObjectMapper objectMapper) {
        this.processor = processor;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        WebSocketSession session = new ConcurrentWebSocketSessionDecorator(raw, 1_000, 256 * 1024);
        UUID owner = (UUID) raw.getAttributes().get(TokenHandshakeInterceptor.OWNER);
        UUID instrument = (UUID) raw.getAttributes().get(TokenHandshakeInterceptor.INSTRUMENT);
        Instant expiresAt = (Instant) raw.getAttributes().get(TokenHandshakeInterceptor.EXPIRES_AT);
        clients.computeIfAbsent(instrument, id -> ConcurrentHashMap.newKeySet()).add(new Client(session, owner));
        long delay = Math.max(0, Duration.between(Instant.now(), expiresAt).toMillis());
        expiry.schedule(() -> close(session, TOKEN_EXPIRED), delay, TimeUnit.MILLISECONDS);

        List<Map<String, Object>> orders = processor.activeOrders(instrument, owner).stream()
                .map(ExecutionsWebSocketHandler::order).toList();
        send(session, Map.of("type", "SNAPSHOT", "instrumentId", instrument, "orders", orders,
                "depth", depth(instrument)));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        clients.values().forEach(set -> set.removeIf(client -> client.session().getId().equals(session.getId())));
    }

    @Override
    public void onProcessed(CommandOutcome outcome) {
        Set<Client> subscribers = clients.get(outcome.instrumentId());
        if (subscribers == null || subscribers.isEmpty()) {
            return;
        }
        UUID incoming = outcome.result().orderId();
        for (EngineEvent event : outcome.result().events()) {
            if (event instanceof TradeExecuted trade) {
                execution(subscribers, trade.buyerId(), trade, trade.buyOrderId(), incoming, outcome);
                execution(subscribers, trade.sellerId(), trade, trade.sellOrderId(), incoming, outcome);
            } else if (event instanceof OrderCancelled cancelled) {
                notifyOwner(subscribers, cancelled.ownerId(), Map.of("type", "EXECUTION",
                        "instrumentId", cancelled.instrumentId(), "orderId", cancelled.orderId(),
                        "filledQuantity", 0, "status", OrderStatus.CANCELLED));
            }
        }
        Map<String, Object> depth = Map.of("type", "DEPTH", "instrumentId", outcome.instrumentId(),
                "depth", depth(outcome.instrumentId()));
        subscribers.forEach(client -> send(client.session(), depth));
    }

    private void execution(Set<Client> subscribers, UUID owner, TradeExecuted trade, UUID orderId, UUID incoming,
                           CommandOutcome outcome) {
        OrderStatus status;
        if (orderId.equals(incoming)) {
            status = outcome.result().status();
        } else {
            status = processor.restingOrder(trade.instrumentId(), orderId).isPresent()
                    ? OrderStatus.PARTIALLY_FILLED : OrderStatus.FILLED;
        }
        notifyOwner(subscribers, owner, Map.of("type", "EXECUTION", "instrumentId", trade.instrumentId(),
                "orderId", orderId, "filledQuantity", trade.quantity(), "priceMinor", trade.priceMinor(),
                "status", status));
    }

    private void notifyOwner(Set<Client> subscribers, UUID owner, Map<String, Object> message) {
        subscribers.stream().filter(client -> client.ownerId().equals(owner))
                .forEach(client -> send(client.session(), message));
    }

    private Map<String, Object> depth(UUID instrument) {
        return Map.of("bids", processor.depth(instrument, Side.BUY, DEPTH_LEVELS),
                "asks", processor.depth(instrument, Side.SELL, DEPTH_LEVELS));
    }

    private static Map<String, Object> order(RestingOrder order) {
        OrderStatus status = order.remainingQuantity() < order.quantity()
                ? OrderStatus.PARTIALLY_FILLED : OrderStatus.NEW;
        return Map.of("orderId", order.orderId(), "side", order.side(), "priceMinor", order.priceMinor(),
                "quantity", order.quantity(), "remainingQuantity", order.remainingQuantity(), "status", status);
    }

    private void send(WebSocketSession session, Object message) {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(message)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize WebSocket message", e);
        } catch (IOException | IllegalStateException e) {
            log.debug("WebSocket send failed: {}", e.getClass().getSimpleName());
        }
    }

    private static void close(WebSocketSession session, CloseStatus status) {
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (IOException e) {
            log.debug("WebSocket close failed: {}", e.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void shutdown() {
        expiry.shutdownNow();
    }
}
