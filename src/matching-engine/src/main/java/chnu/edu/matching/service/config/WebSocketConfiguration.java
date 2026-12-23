package chnu.edu.matching.service.config;

import chnu.edu.matching.service.adapter.in.websocket.ExecutionsWebSocketHandler;
import chnu.edu.matching.service.adapter.in.websocket.TokenHandshakeInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.support.DefaultHandshakeHandler;

/** Реєстрація каналу API-WS-01 з дозволеним origin вебінтерфейсу (2.4.6). */
@Configuration
@EnableWebSocket
public class WebSocketConfiguration implements WebSocketConfigurer {

    private final ExecutionsWebSocketHandler handler;
    private final JwtDecoder jwtDecoder;
    private final MatchingProperties properties;

    public WebSocketConfiguration(ExecutionsWebSocketHandler handler, JwtDecoder jwtDecoder,
                                  MatchingProperties properties) {
        this.handler = handler;
        this.jwtDecoder = jwtDecoder;
        this.properties = properties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        DefaultHandshakeHandler handshake = new DefaultHandshakeHandler();
        handshake.setSupportedProtocols("bearer");
        registry.addHandler(handler, "/ws/v1/instruments/{instrumentId}/executions")
                .setHandshakeHandler(handshake)
                .addInterceptors(new TokenHandshakeInterceptor(jwtDecoder))
                .setAllowedOrigins(properties.security().allowedOrigin().split(","));
    }
}
