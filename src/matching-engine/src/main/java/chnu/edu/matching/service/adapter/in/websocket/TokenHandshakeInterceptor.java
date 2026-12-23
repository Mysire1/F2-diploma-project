package chnu.edu.matching.service.adapter.in.websocket;

import chnu.edu.matching.service.config.RealmRolesConverter;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * Автентифікація каналу API-WS-01 під час рукостискання: браузерний WebSocket не передає заголовок
 * {@code Authorization}, тому токен надходить у {@code Sec-WebSocket-Protocol: bearer, <token>} (2.5.1).
 * Перевіряються підпис, строк дії й роль {@code investor}; власник — claim {@code sub}.
 */
public class TokenHandshakeInterceptor implements HandshakeInterceptor {

    static final String SUBPROTOCOL = "bearer";
    static final String OWNER = "ownerId";
    static final String INSTRUMENT = "instrumentId";
    static final String EXPIRES_AT = "expiresAt";

    private final JwtDecoder jwtDecoder;
    private final RealmRolesConverter roles = new RealmRolesConverter();

    public TokenHandshakeInterceptor(JwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        try {
            UUID instrumentId = instrumentId(request.getURI().getPath());
            Jwt jwt = jwtDecoder.decode(token(request.getHeaders().get("Sec-WebSocket-Protocol")));
            if (!roles.convert(jwt).contains(new SimpleGrantedAuthority("ROLE_investor"))) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            attributes.put(OWNER, UUID.fromString(jwt.getSubject()));
            attributes.put(INSTRUMENT, instrumentId);
            attributes.put(EXPIRES_AT, jwt.getExpiresAt() == null ? Instant.now() : jwt.getExpiresAt());
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                               Exception exception) {
    }

    private static String token(List<String> protocolHeaders) {
        if (protocolHeaders == null) {
            throw new IllegalArgumentException("Sec-WebSocket-Protocol header is missing");
        }
        List<String> values = protocolHeaders.stream()
                .flatMap(header -> Arrays.stream(header.split(",")))
                .map(String::trim)
                .toList();
        int index = values.indexOf(SUBPROTOCOL);
        if (index < 0 || index + 1 >= values.size()) {
            throw new IllegalArgumentException("Bearer token is missing");
        }
        return values.get(index + 1);
    }

    private static UUID instrumentId(String path) {
        String[] segments = path.split("/");
        return UUID.fromString(segments[segments.length - 2]);
    }
}
