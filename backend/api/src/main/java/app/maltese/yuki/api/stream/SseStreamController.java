package app.maltese.yuki.api.stream;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import app.maltese.yuki.api.conversation.ConversationService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

/**
 * HTTP SSE streaming endpoints supporting lossless {@code Last-Event-ID} resume.
 */
@RestController
@RequestMapping("/api/v1")
public final class SseStreamController {

    private final AuthService authService;
    private final ConversationService conversationService;
    private final SseStreamHub streamHub;

    public SseStreamController(
            AuthService authService,
            ConversationService conversationService,
            SseStreamHub streamHub) {
        this.authService = authService;
        this.conversationService = conversationService;
        this.streamHub = streamHub;
    }

    @GetMapping(value = "/conversations/{id}/runs/{runId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamRun(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventIdHeader,
            @RequestParam(value = "last_event_id", required = false) String lastEventIdQuery,
            @PathVariable UUID id,
            @PathVariable UUID runId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        // Verify ownership of both conversation and run before subscribing.
        conversationService.getRunTrace(principal.subjectId(), id, runId);
        String cursor = (lastEventIdHeader != null && !lastEventIdHeader.isBlank())
                ? lastEventIdHeader
                : lastEventIdQuery;
        return streamHub.openRunStream(runId, cursor);
    }

    @GetMapping(value = "/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamUserEvents(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventIdHeader,
            @RequestParam(value = "last_event_id", required = false) String lastEventIdQuery) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        String cursor = (lastEventIdHeader != null && !lastEventIdHeader.isBlank())
                ? lastEventIdHeader
                : lastEventIdQuery;
        return streamHub.openUserStream(principal.subjectId(), cursor);
    }
}
