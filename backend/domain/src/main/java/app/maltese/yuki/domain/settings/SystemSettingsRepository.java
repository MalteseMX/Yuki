package app.maltese.yuki.domain.settings;

import java.util.Map;
import java.util.UUID;

public interface SystemSettingsRepository {

    /**
     * Loads all configured key -> JSON string entries from {@code system_settings}.
     */
    Map<String, String> loadRaw();

    /**
     * Loads the strongly-typed {@link SystemSettings} snapshot, falling back to {@link SystemSettings#DEFAULTS}.
     */
    SystemSettings load();

    /**
     * Upserts the supplied key -> JSON string pairs and returns the updated settings snapshot.
     */
    SystemSettings upsert(Map<String, String> jsonValuesByKey, UUID updatedBy);
}
