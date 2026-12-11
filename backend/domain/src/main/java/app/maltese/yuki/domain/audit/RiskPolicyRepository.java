package app.maltese.yuki.domain.audit;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiskPolicyRepository {

    Optional<RiskPolicy> findActive();

    List<RiskPolicy> listRecent(int limit);

    /**
     * Atomically deactivates any previous active policy and inserts a new active policy version.
     */
    RiskPolicy publish(String specJson, String note, UUID createdBy);
}
