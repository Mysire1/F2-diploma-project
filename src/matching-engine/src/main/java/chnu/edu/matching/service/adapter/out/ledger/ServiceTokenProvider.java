package chnu.edu.matching.service.adapter.out.ledger;

/** Токен сервісного облікового запису (OAuth 2.0 Client Credentials, роль {@code service}) для Ledger. */
@FunctionalInterface
public interface ServiceTokenProvider {

    String token();
}
