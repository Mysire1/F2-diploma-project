package chnu.edu.matching.service.application.order;

import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.service.application.CommandOutcome;
import chnu.edu.matching.service.application.port.ProcessedCommandListener;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Запит-відповідь для синхронного скасування: HTTP-запит чекає, доки потік книги застосує команду
 * {@code CancelOrder} з журналу, і отримує її результат (контракт {@code cancelOrder}: 200, 404 або 409).
 */
public final class CancelRequests implements ProcessedCommandListener {

    private record Key(UUID orderId, UUID ownerId) {
    }

    private final Map<Key, CompletableFuture<CommandOutcome>> pending = new ConcurrentHashMap<>();

    public CompletableFuture<CommandOutcome> expect(UUID orderId, UUID ownerId) {
        return pending.computeIfAbsent(new Key(orderId, ownerId), key -> new CompletableFuture<>());
    }

    public void forget(UUID orderId, UUID ownerId) {
        pending.remove(new Key(orderId, ownerId));
    }

    public CommandOutcome await(CompletableFuture<CommandOutcome> future, UUID orderId, UUID ownerId,
                                Duration timeout) {
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            forget(orderId, ownerId);
            throw new DependencyUnavailableException("Cancellation was not applied within " + timeout, false, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DependencyUnavailableException("Interrupted while waiting for cancellation", false, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    @Override
    public void onProcessed(CommandOutcome outcome) {
        if (outcome.command() instanceof CancelOrder cancel) {
            CompletableFuture<CommandOutcome> future = pending.remove(new Key(cancel.orderId(), cancel.ownerId()));
            if (future != null) {
                future.complete(outcome);
            }
        }
    }
}
