package app.maltese.yuki.runtime.config;

import app.maltese.yuki.domain.media.MediaStoragePort;
import app.maltese.yuki.domain.workspace.ObjectStoragePort;
import app.maltese.yuki.domain.workspace.WorkspaceFileSystem;
import app.maltese.yuki.domain.workspace.WorkspaceNodeRepository;
import app.maltese.yuki.execution.media.InMemoryMediaStorage;
import app.maltese.yuki.execution.media.S3MediaStorage;
import app.maltese.yuki.execution.workspace.InMemoryObjectStorage;
import app.maltese.yuki.execution.workspace.ManagedWorkspaceFileSystem;
import app.maltese.yuki.execution.workspace.S3ObjectStorage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = YukiPersistenceAutoConfiguration.class)
@EnableConfigurationProperties(YukiStorageProperties.class)
public class YukiStorageAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(MediaStoragePort.class)
    public MediaStoragePort mediaStoragePort(
            @Value("${yuki.workspace.storage:s3}") String storageMode,
            YukiStorageProperties s3) {
        if ("memory".equalsIgnoreCase(storageMode)) {
            return new InMemoryMediaStorage();
        }
        return new S3MediaStorage(
                s3.getEndpoint(),
                s3.resolvePublicEndpoint(),
                s3.getRegion(),
                s3.getAccessKey(),
                s3.getSecretKey(),
                s3.resolveMediaBucket());
    }

    @Bean
    @ConditionalOnMissingBean(ObjectStoragePort.class)
    public ObjectStoragePort objectStoragePort(
            @Value("${yuki.workspace.storage:s3}") String storageMode,
            YukiStorageProperties s3) {
        if ("memory".equalsIgnoreCase(storageMode)) {
            return new InMemoryObjectStorage();
        }
        return new S3ObjectStorage(
                s3.getEndpoint(),
                s3.getRegion(),
                s3.getAccessKey(),
                s3.getSecretKey(),
                s3.resolveWorkspaceBucket());
    }

    @Bean
    @ConditionalOnMissingBean(WorkspaceFileSystem.class)
    @ConditionalOnBean({WorkspaceNodeRepository.class, ObjectStoragePort.class})
    public WorkspaceFileSystem workspaceFileSystem(
            WorkspaceNodeRepository repository,
            ObjectStoragePort objectStorage) {
        return new ManagedWorkspaceFileSystem(repository, objectStorage);
    }
}
