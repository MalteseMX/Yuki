package app.maltese.yuki.worker.config;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.agent.CoreMemoryDeltaProvider;
import app.maltese.yuki.domain.agent.MediaHydrator;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.catalog.ModelProvider;
import app.maltese.yuki.domain.catalog.ProviderModel;
import app.maltese.yuki.domain.media.EphemeralMediaStore;
import app.maltese.yuki.domain.media.MediaAssetRepository;
import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.memory.CoreMemoryRepository;
import app.maltese.yuki.domain.memory.EmbeddingPort;
import app.maltese.yuki.domain.memory.MemoryGraphPort;
import app.maltese.yuki.domain.settings.SystemSettings;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.execution.media.StorageMediaHydrator;
import app.maltese.yuki.memory.CoreMemoryDeltaService;
import app.maltese.yuki.memory.EmbeddingCachePort;
import app.maltese.yuki.memory.Neo4jMemoryGraphRepository;
import app.maltese.yuki.memory.OpenAiEmbeddingClient;
import app.maltese.yuki.worker.memory.RedisEmbeddingCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.util.List;

@Configuration
public class WorkerMemoryConfig {

    private static final Logger log = LoggerFactory.getLogger(WorkerMemoryConfig.class);

    @Bean
    @ConditionalOnMissingBean
    public MediaHydrator mediaHydrator(
            MediaAssetRepository mediaAssets,
            MediaStoragePort mediaStorage,
            ObjectProvider<EphemeralMediaStore> ephemeralMediaStoreProvider) {
        return new StorageMediaHydrator(
                mediaAssets,
                mediaStorage,
                ephemeralMediaStoreProvider.getIfAvailable(EphemeralMediaStore::noop));
    }

    @Bean
    public EmbeddingCachePort embeddingCachePort(StringRedisTemplate redis, RedisKeys keys) {
        return new RedisEmbeddingCache(redis, keys);
    }

    @Bean
    public EmbeddingPort embeddingPort(
            ModelCatalogRepository catalog,
            SystemSettingsRepository settingsRepo,
            CredentialCipher cipher,
            @Value("${yuki.embedding.base-url:}") String fallbackBaseUrl,
            @Value("${yuki.embedding.api-key:}") String fallbackApiKey,
            @Value("${yuki.embedding.model:text-embedding-3-small}") String fallbackModel,
            @Value("${yuki.embedding.dims:1536}") int fallbackDims,
            EmbeddingCachePort cache) {
        return new OpenAiEmbeddingClient(() -> {
            SystemSettings settings = settingsRepo.load();
            String model = (settings.embeddingModel() != null && !settings.embeddingModel().isBlank())
                    ? settings.embeddingModel()
                    : fallbackModel;
            int dims = fallbackDims > 0 ? fallbackDims : 1536;
            ModelProvider matchedProvider = null;
            RawJson matchedMetadata = RawJson.EMPTY_OBJECT;
            List<ProviderModel> embeddingModels = catalog.listModels(null, "embedding", true);
            for (ProviderModel pm : embeddingModels) {
                if (pm.modelId().equals(model)) {
                    if (pm.embeddingDimensions() > 0) {
                        dims = pm.embeddingDimensions();
                    }
                    matchedProvider = catalog.findProviderById(pm.providerId()).orElse(null);
                    matchedMetadata = pm.metadata();
                    break;
                }
            }
            if (matchedProvider == null || !matchedProvider.enabled() || !matchedProvider.hasApiKey()) {
                matchedProvider = catalog.findDefaultEnabledProvider("llm").orElse(null);
            }
            if (matchedProvider != null && matchedProvider.hasApiKey()) {
                try {
                    String key = cipher.decrypt(
                            new EncryptedSecret(matchedProvider.apiKeyEnc(), matchedProvider.keyVersion()));
                    return new OpenAiEmbeddingClient.EmbeddingConfig(
                            matchedProvider.baseUrl(), key, model, dims, matchedMetadata);
                } catch (RuntimeException ex) {
                    log.warn("Failed to decrypt embedding provider id={}; falling back to static config: {}",
                            matchedProvider.id(), ex.getMessage());
                }
            }
            if (fallbackApiKey == null || fallbackApiKey.isBlank()) {
                return null;
            }
            return new OpenAiEmbeddingClient.EmbeddingConfig(fallbackBaseUrl, fallbackApiKey, model, dims);
        }, cache);
    }

    @Bean
    public MemoryGraphPort memoryGraphPort(
            @Value("${yuki.neo4j.enabled:false}") boolean enabled,
            @Value("${yuki.neo4j.uri:bolt://localhost:7687}") String uri,
            @Value("${yuki.neo4j.username:neo4j}") String username,
            @Value("${yuki.neo4j.password:}") String password,
            @Value("${yuki.neo4j.database:neo4j}") String database,
            @Value("${yuki.embedding.dims:1536}") int embeddingDims,
            EmbeddingPort embeddingPort,
            Clock clock) {
        if (!enabled || uri == null || uri.isBlank()) {
            return MemoryGraphPort.noop();
        }
        return new Neo4jMemoryGraphRepository(uri, username, password, database, embeddingPort, embeddingDims, clock);
    }

    @Bean
    public CoreMemoryDeltaProvider coreMemoryDeltaProvider(CoreMemoryRepository coreMemoryRepository) {
        return new CoreMemoryDeltaService(coreMemoryRepository);
    }
}
