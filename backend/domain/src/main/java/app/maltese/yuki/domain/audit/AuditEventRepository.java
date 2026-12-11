package app.maltese.yuki.domain.audit;

import java.util.List;
import java.util.UUID;

public interface AuditEventRepository {

    AuditEvent record(NewAuditEvent event);

    List<AuditEvent> listRecent(UUID userIdFilter, String categoryFilter, int limit);
}
