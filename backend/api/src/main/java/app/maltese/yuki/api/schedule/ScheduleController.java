package app.maltese.yuki.api.schedule;

import app.maltese.yuki.api.auth.AuthPrincipal;
import app.maltese.yuki.api.auth.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public final class ScheduleController {

    private final AuthService authService;
    private final ScheduleService scheduleService;

    public ScheduleController(AuthService authService, ScheduleService scheduleService) {
        this.authService = authService;
        this.scheduleService = scheduleService;
    }

    public record CreateScheduleRequest(
            @NotBlank String name,
            @NotBlank String scheduleType,
            String cronExpr,
            Integer intervalMinutes,
            Instant runAt,
            String timezone,
            @NotBlank String promptPayload,
            Boolean enabled
    ) {
    }

    public record UpdateScheduleRequest(
            String name,
            String cronExpr,
            Integer intervalMinutes,
            Instant runAt,
            String timezone,
            String promptPayload,
            Boolean enabled
    ) {
    }

    @GetMapping("/schedules")
    public Map<String, List<ScheduleService.ScheduleView>> listAll(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return Map.of("items", scheduleService.listAll(principal.subjectId()));
    }

    @GetMapping("/assistants/{assistantId}/schedules")
    public Map<String, List<ScheduleService.ScheduleView>> listByAssistant(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return Map.of("items", scheduleService.listByAssistant(principal.subjectId(), assistantId));
    }

    @PostMapping("/assistants/{assistantId}/schedules")
    @ResponseStatus(HttpStatus.CREATED)
    public ScheduleService.ScheduleView create(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID assistantId,
            @Valid @RequestBody CreateScheduleRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return scheduleService.create(
                principal.subjectId(),
                assistantId,
                body.name(),
                body.scheduleType(),
                body.cronExpr(),
                body.intervalMinutes(),
                body.runAt(),
                body.timezone(),
                body.promptPayload(),
                body.enabled());
    }

    @PatchMapping("/schedules/{scheduleId}")
    public ScheduleService.ScheduleView update(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID scheduleId,
            @RequestBody UpdateScheduleRequest body) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        return scheduleService.update(
                principal.subjectId(),
                scheduleId,
                body.name(),
                body.cronExpr(),
                body.intervalMinutes(),
                body.runAt(),
                body.timezone(),
                body.promptPayload(),
                body.enabled());
    }

    @DeleteMapping("/schedules/{scheduleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable UUID scheduleId) {
        AuthPrincipal principal = authService.authenticateBearer(authHeader);
        scheduleService.delete(principal.subjectId(), scheduleId);
    }
}
