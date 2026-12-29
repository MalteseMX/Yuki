package app.maltese.yuki.execution.tool;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.common.event.EventType;
import app.maltese.yuki.common.event.SchemaVersion;
import app.maltese.yuki.common.kafka.KafkaPartitionKeys;
import app.maltese.yuki.common.kafka.KafkaTopics;
import app.maltese.yuki.domain.agent.WsEventPublisher;
import app.maltese.yuki.domain.agent.WsEventType;
import app.maltese.yuki.domain.assistant.AssistantMessage;
import app.maltese.yuki.domain.assistant.AssistantRepository;
import app.maltese.yuki.domain.assistant.MessageRole;
import app.maltese.yuki.domain.assistant.MessageSenderType;
import app.maltese.yuki.domain.assistant.NewAssistantMessage;
import app.maltese.yuki.domain.outbox.OutboxEvent;
import app.maltese.yuki.domain.outbox.OutboxRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.tool.ProgramAccess;
import app.maltese.yuki.domain.tool.ToolExecContext;
import app.maltese.yuki.domain.tool.ToolHandler;
import app.maltese.yuki.domain.tool.ToolResult;
import app.maltese.yuki.domain.tool.ToolRisk;
import app.maltese.yuki.domain.tool.ToolSpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Core built-in {@code send_message} tool for the main Assistant (strictly forbidden for sub-agents).
 * Persists a structured assistant message bubble, broadcasts {@code message.created} over WebSocket,
 * and emits an offline mobile push event to Debezium Outbox ({@code yuki.push.outbound}).
 */
public final class SendMessageTool implements ToolHandler {

    public static final String TOOL_NAME = "send_message";

    public static final ToolSpec SPEC = new ToolSpec(
            TOOL_NAME,
            "Send a message bubble directly to the user in the current assistant chat.",
            new RawJson("""
                    {
                      "type": "object",
                      "properties": {
                        "text": {"type": "string", "description": "Markdown text message to send to the user."},
                        "replyToSeq": {"type": "integer", "description": "Optional message seq to quote/reply to."},
                        "parts": {"type": "array", "description": "Optional structured message parts (text/image/file/web_sources/browser_entry)."}
                      },
                      "required": ["text"]
                    }
                    """),
            ToolRisk.SAFE,
            ProgramAccess.NONE);

    private final AssistantRepository assistantRepository;
    private final WsEventPublisher wsPublisher;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper mapper;

    public SendMessageTool(
            AssistantRepository assistantRepository,
            WsEventPublisher wsPublisher,
            OutboxRepository outboxRepository,
            ObjectMapper mapper) {
        this.assistantRepository = DomainPreconditions.requireNonNull(assistantRepository, "assistantRepository");
        this.wsPublisher = wsPublisher == null ? WsEventPublisher.noop() : wsPublisher;
        this.outboxRepository = outboxRepository;
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public ToolResult execute(ToolExecContext context, String argumentsJson) {
        DomainPreconditions.requireNonNull(context, "context");
        if (context.isSubAgent()) {
            return ToolResult.failed("send_message is forbidden for sub-agents (depth=" + context.depth() + ")");
        }

        JsonNode args = mapper.readTree(argumentsJson == null || argumentsJson.isBlank() ? "{}" : argumentsJson);
        String text = args.has("text") && !args.get("text").isNull() ? args.get("text").asString() : "";
        Long replyToSeq = null;
        if (args.has("replyToSeq") && args.get("replyToSeq").isNumber()) {
            long v = args.get("replyToSeq").asLong();
            if (v > 0) {
                replyToSeq = v;
            }
        }

        List<Object> parts = new ArrayList<>();
        if (args.has("parts") && args.get("parts").isArray() && !args.get("parts").isEmpty()) {
            for (JsonNode p : args.get("parts")) {
                parts.add(mapper.treeToValue(p, Object.class));
            }
        } else if (!text.isBlank()) {
            parts.add(Map.of("type", "text", "text", text));
        }

        if (text.isBlank() && parts.isEmpty()) {
            return ToolResult.failed("send_message requires non-empty text or parts");
        }

        String partsJson = mapper.writeValueAsString(parts);
        AssistantMessage saved = assistantRepository.appendMessage(new NewAssistantMessage(
                context.userId(),
                context.assistantId(),
                null,
                MessageRole.ASSISTANT,
                MessageSenderType.SEND_MESSAGE_TOOL,
                context.runId(),
                context.toolCallId(),
                text,
                new RawJson(partsJson),
                replyToSeq));

        Map<String, Object> wsPayload = new LinkedHashMap<>();
        wsPayload.put("id", saved.id().toString());
        wsPayload.put("userId", saved.userId().toString());
        wsPayload.put("assistantId", saved.assistantId().toString());
        wsPayload.put("seq", saved.seq());
        wsPayload.put("clientMsgId", saved.clientMsgId());
        wsPayload.put("role", saved.role().wireValue());
        wsPayload.put("senderType", saved.senderType().wireValue());
        wsPayload.put("runId", saved.runId() == null ? null : saved.runId().toString());
        wsPayload.put("toolCallId", saved.toolCallId() == null ? null : saved.toolCallId().toString());
        wsPayload.put("contentText", saved.contentText());
        wsPayload.put("parts", parts);
        wsPayload.put("replyToSeq", saved.replyToSeq());
        wsPayload.put("createdAt", saved.createdAt().toString());
        wsPayload.put("updatedAt", saved.updatedAt().toString());
        wsPublisher.publishToUser(
                context.userId(),
                context.assistantId(),
                WsEventType.MESSAGE_CREATED,
                mapper.writeValueAsString(wsPayload));

        if (outboxRepository != null) {
            Map<String, Object> pushPayload = new LinkedHashMap<>();
            pushPayload.put("userId", context.userId().toString());
            pushPayload.put("assistantId", context.assistantId().toString());
            pushPayload.put("messageId", saved.id().toString());
            pushPayload.put("seq", saved.seq());
            pushPayload.put("preview", text.length() <= 140 ? text : text.substring(0, 140) + "...");
            outboxRepository.publish(new OutboxEvent(
                    UuidV7.next(),
                    KafkaTopics.AGGREGATE_PUSH_OUTBOUND,
                    saved.id().toString(),
                    KafkaPartitionKeys.forUser(context.userId()),
                    EventType.PUSH_OUTBOUND_SEND,
                    SchemaVersion.V1,
                    context.userId(),
                    "",
                    mapper.writeValueAsString(pushPayload)));
        }

        return ToolResult.ok(mapper.writeValueAsString(Map.of(
                "messageId", saved.id().toString(),
                "seq", saved.seq(),
                "delivered", true)));
    }
}
