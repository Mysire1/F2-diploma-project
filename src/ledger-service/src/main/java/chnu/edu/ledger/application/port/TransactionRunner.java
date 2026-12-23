package chnu.edu.ledger.application.port;

import java.util.function.Supplier;

/** Межа локальної транзакції Ledger DB; реалізація — Spring {@code TransactionTemplate}. */
@FunctionalInterface
public interface TransactionRunner {

    <T> T inTransaction(Supplier<T> work);
}
