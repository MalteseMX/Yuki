package app.maltese.yuki.domain.catalog;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ModelCatalogRepository {

    ModelProvider createProvider(NewModelProvider provider);

    Optional<ModelProvider> findProviderById(UUID id);

    List<ModelProvider> listEnabledProviders();

    List<ModelProvider> listAllProviders();

    ModelProvider updateProviderEnabled(UUID id, boolean enabled);

    ModelPrice createPrice(NewModelPrice price);

    Optional<ModelPrice> findActivePrice(String modelName, Instant asOf);
}
