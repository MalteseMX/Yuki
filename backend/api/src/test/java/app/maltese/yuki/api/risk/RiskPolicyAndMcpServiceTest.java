package app.maltese.yuki.api.risk;

import app.maltese.yuki.api.mcp.McpServerService;
import app.maltese.yuki.audit.PolicyCache;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.crypto.EncryptedSecret;
import app.maltese.yuki.common.redis.RedisKeys;
import app.maltese.yuki.domain.audit.AuditEventRepository;
import app.maltese.yuki.domain.audit.RiskPolicy;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.mcp.McpServer;
import app.maltese.yuki.domain.mcp.McpServerRepository;
import app.maltese.yuki.domain.mcp.NewMcpServer;
import app.maltese.yuki.execution.mcp.HttpMcpClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RiskPolicyAndMcpServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void publishingRiskPolicyUpdatesCacheAuditsAndBroadcastsRedisPubSub() {
        RiskPolicyRepository policyRepo = mock(RiskPolicyRepository.class);
        AuditEventRepository auditRepo = mock(AuditEventRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisKeys keys = RedisKeys.of("test");

        String spec = "{\"rules\":[{\"id\":\"r1\",\"action\":\"REQUIRE_USER_APPROVAL\",\"toolPattern\":\"mcp__.*\"}]}";
        when(policyRepo.publish(eq(spec), eq("enable mcp approval"), any()))
                .thenReturn(new RiskPolicy(5L, true, spec, "enable mcp approval", UUID.randomUUID(), Instant.now()));

        PolicyCache cache = new PolicyCache(null, MAPPER);
        RiskPolicyService service = new RiskPolicyService(policyRepo, auditRepo, cache, redis, keys, MAPPER);

        RiskPolicyService.RiskPolicyView view = service.publishPolicy(
                UUID.randomUUID(), MAPPER.readTree(spec), "enable mcp approval");

        assertThat(view.version()).isEqualTo(5L);
        assertThat(cache.currentVersion()).isEqualTo(5L);
        verify(redis).convertAndSend(eq(keys.riskPolicyChannel()), contains("\"version\":5"));
        verify(auditRepo).record(any());
    }

    @Test
    void mcpServerServiceEncryptsAuthHeadersAndManagesCrud() {
        McpServerRepository repo = mock(McpServerRepository.class);
        CredentialCipher cipher = CredentialCipher.fromBase64(
                Base64.getEncoder().encodeToString(new byte[32]), "v1");
        HttpMcpClient mcpClient = new HttpMcpClient(repo, cipher, null, MAPPER, true);
        McpServerService service = new McpServerService(repo, mcpClient, cipher, MAPPER);

        UUID userId = UUID.randomUUID();
        when(repo.create(any(NewMcpServer.class))).thenAnswer(inv -> {
            NewMcpServer n = inv.getArgument(0);
            assertThat(n.hasAuth()).isTrue();
            assertThat(cipher.decrypt(new EncryptedSecret(n.headersEnc(), n.keyVersion()))).contains("Bearer secret");
            return new McpServer(
                    n.id(), n.userId(), n.name(), "http", n.endpoint(), "[]",
                    n.headersEnc(), n.keyVersion(), n.hasAuth(), n.enabled(), "[]",
                    Instant.now(), Instant.now());
        });

        McpServerService.McpServerView created = service.create(
                userId, "My MCP", "http://127.0.0.1:9999/mcp",
                Map.of("Authorization", "Bearer secret"), true, false);
        assertThat(created.name()).isEqualTo("My MCP");
        assertThat(created.hasAuth()).isTrue();

        when(repo.delete(userId, created.id())).thenReturn(true);
        service.delete(userId, created.id());
        verify(repo).delete(userId, created.id());
    }
}
