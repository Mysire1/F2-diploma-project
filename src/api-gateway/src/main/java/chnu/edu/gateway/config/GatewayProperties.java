package chnu.edu.gateway.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("gateway")
public record GatewayProperties(Security security, List<String> allowedOrigins) {

    public GatewayProperties {
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }

    public record Security(String issuer, String audience, String publicKeyLocation, String jwkSetUri) {
    }
}
