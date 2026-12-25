package chnu.edu.portfolio.adapter.out.scoring;

import io.micrometer.observation.ObservationRegistry;
import chnu.edu.portfolio.application.ScoringUnavailableException;
import chnu.edu.portfolio.application.port.ScoringGateway;
import chnu.edu.portfolio.domain.CampaignOffer;
import chnu.edu.portfolio.domain.RatingClass;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

public class ScoringRestClient implements ScoringGateway {

    static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final RestClient http;
    private final ServiceTokenProvider tokens;
    private final CircuitBreaker circuitBreaker;

    public ScoringRestClient(String baseUrl, ServiceTokenProvider tokens, CircuitBreaker circuitBreaker,
                             ObservationRegistry observations) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build());
        factory.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder().observationRegistry(observations).baseUrl(baseUrl).requestFactory(factory).build();
        this.tokens = tokens;
        this.circuitBreaker = circuitBreaker;
    }

    record Offer(UUID campaignId, String title, long sharePriceMinor, int score, String ratingClass,
                 int expectedReturnBp, int lossProbabilityBp) {
    }

    record OfferList(List<Offer> items) {
    }

    @Override
    public List<CampaignOffer> fundraisingOffers() {
        OfferList list;
        try {
            list = circuitBreaker.executeSupplier(() -> http.get()
                    .uri("/internal/v1/assessments")
                    .headers(h -> h.setBearerAuth(tokens.token()))
                    .retrieve()
                    .body(OfferList.class));
        } catch (CallNotPermittedException e) {
            throw new ScoringUnavailableException("Scoring circuit breaker is open", e);
        } catch (RestClientException | IllegalStateException e) {
            throw new ScoringUnavailableException("Scoring Service is unavailable", e);
        }
        if (list == null || list.items() == null) {
            return List.of();
        }
        return list.items().stream()
                .map(offer -> new CampaignOffer(offer.campaignId(), offer.title(), offer.sharePriceMinor(),
                        offer.score(), RatingClass.valueOf(offer.ratingClass()), offer.expectedReturnBp(),
                        offer.lossProbabilityBp()))
                .toList();
    }
}
