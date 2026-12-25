package chnu.edu.campaign.domain;

import java.time.LocalDate;
import java.util.Objects;

public record IssuerProfile(String legalName, String regionCode, String industryCode, LocalDate foundedOn) {

    public IssuerProfile {
        Objects.requireNonNull(legalName, "legalName");
        Objects.requireNonNull(regionCode, "regionCode");
        Objects.requireNonNull(industryCode, "industryCode");
        Objects.requireNonNull(foundedOn, "foundedOn");
    }
}
