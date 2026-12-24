package chnu.edu.distribution.application.port;

import chnu.edu.distribution.domain.Holder;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface HolderRegister {

    List<Holder> holders(UUID instrumentId, Instant asOf);
}
