package app.maltese.yuki.runtime.config;

import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.domain.browser.BrowserLockPort;
import app.maltese.yuki.domain.browser.BrowserProvider;
import app.maltese.yuki.domain.browser.BrowserSandboxRepository;
import app.maltese.yuki.domain.browser.BrowserTicketStore;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.execution.browser.BrowserAuditRecorder;
import app.maltese.yuki.execution.browser.BrowserConfig;
import app.maltese.yuki.execution.browser.BrowserDaemonClient;
import app.maltese.yuki.execution.browser.BrowserWorkspaceSyncService;
import app.maltese.yuki.execution.browser.DisabledBrowserProvider;
import app.maltese.yuki.execution.browser.E2bBrowserProvider;
import app.maltese.yuki.execution.browser.E2bHttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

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
            BrowserConfig config,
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
        if (!config.enabled()) {
            return new DisabledBrowserProvider();
        }
        BrowserSandboxRepository sandboxRepository = sandboxRepositoryProvider.getObject();
        BrowserTicketStore ticketStore = ticketStoreProvider.getObject();
        WorkspaceFileSystem workspaceFileSystem = workspaceFileSystemProvider.getObject();
        BrowserLockPort lockPort = lockPortProvider.getIfAvailable(BrowserLockPort::inMemory);
        BrowserAuditRecorder auditRecorder = new BrowserAuditRecorder(
                auditRepositoryProvider.getIfAvailable(),
                telemetryPublisherProvider.getIfAvailable(TelemetryPublisher::noop),
                mapper);
        BrowserDaemonClient daemonClient = new BrowserDaemonClient(null, mapper, config.allowPrivateNav());
        E2bHttpClient e2bClient = config.isLocalMode()
                ? null
                : new E2bHttpClient(
                        config.e2bApiBaseUrl(),
                        config.e2bApiKey(),
                        config.e2bSandboxDomain(),
                        null,
                        mapper);
        BrowserWorkspaceSyncService syncService = new BrowserWorkspaceSyncService(workspaceFileSystem, daemonClient);
        return new E2bBrowserProvider(
                config,
                sandboxRepository,
                ticketStore,
                cipher,
                e2bClient,
                daemonClient,
                syncService,
                config::daemonUpstreamBaseUrl,
                lockPort,
                auditRecorder,
                creditServiceProvider.getIfAvailable(),
                clock);
    }
}
