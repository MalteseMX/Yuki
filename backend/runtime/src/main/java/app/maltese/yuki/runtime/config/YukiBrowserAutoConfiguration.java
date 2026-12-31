package app.maltese.yuki.runtime.config;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandboxRepository;
import app.maltese.yuki.domain.browser.BrowserTicketStore;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.execution.browser.BrowserAuditRecorder;
import app.maltese.yuki.execution.browser.BrowserConfig;
import app.maltese.yuki.execution.browser.BrowserDaemonClient;
import app.maltese.yuki.execution.browser.BrowserWorkspaceSyncService;
import app.maltese.yuki.execution.browser.CatalogBrowserConfigSupplier;
import app.maltese.yuki.execution.browser.DisabledBrowserProvider;
import app.maltese.yuki.execution.browser.E2bBrowserProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        YukiCoreAutoConfiguration.class,
        YukiPersistenceAutoConfiguration.class,
        YukiRedisAutoConfiguration.class,
        YukiStorageAutoConfiguration.class
})
@EnableConfigurationProperties({YukiBrowserProperties.class, YukiStorageProperties.class})
public class YukiBrowserAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public BrowserConfig browserConfig(YukiBrowserProperties browserProps, YukiStorageProperties storageProps) {
        return browserProps.toBrowserConfig(storageProps);
    }

    @Bean
    @ConditionalOnMissingBean(BrowserProvider.class)
    public BrowserProvider browserProvider(
            BrowserConfig baseConfig,
            ObjectProvider<ModelCatalogRepository> catalogProvider,
            ObjectProvider<BrowserSandboxRepository> sandboxRepositoryProvider,
            ObjectProvider<BrowserTicketStore> ticketStoreProvider,
            ObjectProvider<BrowserLockPort> lockPortProvider,
            ObjectProvider<AuditEventRepository> auditRepositoryProvider,
            ObjectProvider<TelemetryPublisher> telemetryPublisherProvider,
            ObjectProvider<CreditService> creditServiceProvider,
            CredentialCipher cipher,
            ObjectProvider<WorkspaceFileSystem> workspaceFileSystemProvider,
            ObjectMapper mapper,
            Clock clock) {
        BrowserSandboxRepository sandboxRepository = sandboxRepositoryProvider.getIfAvailable();
        BrowserTicketStore ticketStore = ticketStoreProvider.getIfAvailable();
        WorkspaceFileSystem workspaceFileSystem = workspaceFileSystemProvider.getIfAvailable();
        ModelCatalogRepository catalog = catalogProvider.getIfAvailable();

        if (sandboxRepository == null || workspaceFileSystem == null) {
            return new DisabledBrowserProvider();
        }
        if (catalog == null && !(baseConfig.isLocalMode() && baseConfig.enabled())) {
            return new DisabledBrowserProvider();
        }

        Supplier<BrowserConfig> configSupplier = catalog != null
                ? new CatalogBrowserConfigSupplier(catalog, cipher, mapper, baseConfig)
                : () -> baseConfig;

        BrowserLockPort lockPort = lockPortProvider.getIfAvailable(BrowserLockPort::inMemory);
        BrowserAuditRecorder auditRecorder = new BrowserAuditRecorder(
                auditRepositoryProvider.getIfAvailable(),
                telemetryPublisherProvider.getIfAvailable(TelemetryPublisher::noop),
                mapper);
        BrowserDaemonClient daemonClient = new BrowserDaemonClient(null, mapper, baseConfig.allowPrivateNav());
        BrowserWorkspaceSyncService syncService = new BrowserWorkspaceSyncService(workspaceFileSystem, daemonClient);
        return new E2bBrowserProvider(
                configSupplier,
                sandboxRepository,
                ticketStore,
                cipher,
                null,
                daemonClient,
                syncService,
                null,
                lockPort,
                auditRecorder,
                creditServiceProvider.getIfAvailable(),
                clock);
    }
}
