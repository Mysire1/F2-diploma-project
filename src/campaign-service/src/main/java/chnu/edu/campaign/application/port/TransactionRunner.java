package chnu.edu.campaign.application.port;

import java.util.function.Supplier;

/** Межа локальної транзакції Campaign DB; реалізація — Spring {@code TransactionTemplate}. */
@FunctionalInterface
public interface TransactionRunner {

    <T> T inTransaction(Supplier<T> work);
}
