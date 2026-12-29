package app.maltese.yuki.domain.llm;

import app.maltese.yuki.domain.shared.DomainPreconditions;

import java.util.List;

/**
 * Canonical OpenAI Responses API input/output item (message, reasoning with encrypted_content,
 * function_call, or function_call_output).
 */
public record LlmInputItem(
        String type,
        String id,
        String role,
        List<LlmContentPart> content,
        String callId,
        String name,
        String arguments,
        String output,
        String encryptedContent,
        List<String> reasoningSummary
) {

    public LlmInputItem {
        DomainPreconditions.requireNonBlank(type, "type");
        content = content == null ? List.of() : List.copyOf(content);
        reasoningSummary = reasoningSummary == null ? List.of() : List.copyOf(reasoningSummary);
    }

    public static LlmInputItem userText(String text) {
        return new LlmInputItem(
                "message", null, "user", List.of(LlmContentPart.inputText(text)),
                null, null, null, null, null, List.of());
    }

    public static LlmInputItem userMessage(List<LlmContentPart> parts) {
        List<LlmContentPart> safeParts = (parts == null || parts.isEmpty())
                ? List.of(LlmContentPart.inputText(""))
                : List.copyOf(parts);
        return new LlmInputItem(
                "message", null, "user", safeParts,
                null, null, null, null, null, List.of());
    }

    public static LlmInputItem assistantText(String id, String text) {
        return new LlmInputItem(
                "message", id, "assistant", List.of(LlmContentPart.outputText(text)),
                null, null, null, null, null, List.of());
    }

    public static LlmInputItem reasoning(String id, String encryptedContent, List<String> summary) {
        return new LlmInputItem(
                "reasoning", id, null, List.of(),
                null, null, null, null, encryptedContent, summary);
    }

    public static LlmInputItem functionCall(String id, String callId, String name, String arguments) {
        return new LlmInputItem(
                "function_call", id, null, List.of(),
                callId, name, arguments == null ? "{}" : arguments, null, null, List.of());
    }

    public static LlmInputItem functionCallOutput(String callId, String output) {
        return new LlmInputItem(
                "function_call_output", null, null, List.of(),
                callId, null, null, output == null ? "" : output, null, List.of());
    }

    public static LlmInputItem functionCallOutput(String callId, String output, List<LlmContentPart> contentParts) {
        List<LlmContentPart> safeParts = contentParts == null ? List.of() : List.copyOf(contentParts);
        return new LlmInputItem(
                "function_call_output", null, null, safeParts,
                callId, null, null, output == null ? "" : output, null, List.of());
    }
}
