package app.maltese.yuki.worker.config;

import app.maltese.yuki.agent.billing.BillingLlmClient;
import app.maltese.yuki.domain.billing.CreditService;
import app.maltese.yuki.agent.llm.OpenAiResponsesClient;
import app.maltese.yuki.agent.llm.ResilientLlmGateway;
import app.maltese.yuki.agent.safety.LlmToolReviewer;
import app.maltese.yuki.agent.telemetry.TelemetryLlmClient;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.domain.catalog.ModelCatalogRepository;
import app.maltese.yuki.domain.llm.LlmClient;
import app.maltese.yuki.domain.llm.RateLimitPort;
import app.maltese.yuki.domain.settings.SystemSettingsRepository;
import app.maltese.yuki.domain.shared.ReasoningEffort;
import app.maltese.yuki.domain.telemetry.TelemetryPublisher;
import app.maltese.yuki.domain.tool.ToolReviewer;
import app.maltese.yuki.worker.observability.YukiMetrics;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;

@Configuration
public class WorkerLlmConfig {

    @Bean
    public LlmClient workerLlmClient(
            ModelCatalogRepository catalog,
            CredentialCipher cipher,
            RateLimitPort rateLimitPort,
            CreditService creditService,
            TelemetryPublisher telemetryPublisher,
            YukiMetrics metrics,
            ObjectMapper mapper,
            Clock clock,
            @Value("${yuki.llm.request-timeout-seconds:600}") long timeoutSeconds,
            @Value("${yuki.telemetry.archive-raw-payloads:true}") boolean archiveRawPayloads) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
        Duration timeout = Duration.ofSeconds(timeoutSeconds);
        ResilientLlmGateway.ProviderClientFactory factory = (provider, apiKey) ->
                new OpenAiResponsesClient(provider.baseUrl(), apiKey, httpClient, mapper, timeout);
        ResilientLlmGateway gateway = new ResilientLlmGateway(catalog, cipher, factory, rateLimitPort, null);
        BillingLlmClient billed = new BillingLlmClient(gateway, creditService, mapper);
        return new TelemetryLlmClient(
                billed, telemetryPublisher, creditService, mapper, archiveRawPayloads,
                metrics::recordLlmSpan, clock);
    }

    @Bean
    public ToolReviewer workerToolReviewer(
            LlmClient llmClient,
            SystemSettingsRepository settingsRepo,
            @Value("${yuki.safety.reviewer-model:gpt-4.1-mini}") String fallbackReviewerModel,
            ObjectMapper mapper) {
        return new LlmToolReviewer(
                llmClient,
                () -> {
                    String model = settingsRepo.load().reviewerModel();
                    return (model == null || model.isBlank()) ? fallbackReviewerModel : model;
                },
                () -> parseEffort(settingsRepo.load().reviewerReasoningEffort()),
                mapper);
    }

    private static ReasoningEffort parseEffort(String raw) {
        if (raw == null || raw.isBlank() || "off".equalsIgnoreCase(raw) || "none".equalsIgnoreCase(raw)) {
            return ReasoningEffort.NONE;
        }
        try {
            return ReasoningEffort.fromWire(raw.trim().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return ReasoningEffort.NONE;
        }
    }
}
