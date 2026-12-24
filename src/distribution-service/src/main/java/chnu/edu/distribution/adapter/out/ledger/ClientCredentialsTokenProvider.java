package chnu.edu.distribution.adapter.out.ledger;

import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;

public class ClientCredentialsTokenProvider implements ServiceTokenProvider {

    private final OAuth2AuthorizedClientManager clients;
    private final String registrationId;

    public ClientCredentialsTokenProvider(OAuth2AuthorizedClientManager clients, String registrationId) {
        this.clients = clients;
        this.registrationId = registrationId;
    }

    @Override
    public String token() {
        OAuth2AuthorizedClient client = clients.authorize(OAuth2AuthorizeRequest.withClientRegistrationId(registrationId)
                .principal("distribution-service")
                .build());
        if (client == null) {
            throw new IllegalStateException("Service token is not available for " + registrationId);
        }
        return client.getAccessToken().getTokenValue();
    }
}
