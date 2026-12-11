package app.maltese.yuki.worker.push;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Expo Push HTTP API delivery client ({@code https://exp.host/--/api/v2/push/send}) for offline
 * mobile notifications emitted via {@code yuki.push.outbound}.
 */
public final class ExpoPushDeliveryClient implements PushDeliveryClient {

    private static final Logger log = LoggerFactory.getLogger(ExpoPushDeliveryClient.class);

    private final URI endpoint;
    private final String accessToken;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public ExpoPushDeliveryClient(String endpoint, String accessToken, ObjectMapper mapper) {
        this.endpoint = URI.create((endpoint == null || endpoint.isBlank())
                ? "https://exp.host/--/api/v2/push/send"
                : endpoint.trim());
        this.accessToken = accessToken == null ? "" : accessToken.trim();
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    @Override
    public void sendBatch(List<String> pushTokens, String title, String body, Map<String, Object> data) {
        if (pushTokens == null || pushTokens.isEmpty()) {
            return;
        }
        List<Map<String, Object>> messages = new ArrayList<>(pushTokens.size());
        for (String token : pushTokens) {
            if (token == null || token.isBlank()) {
                continue;
            }
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("to", token.trim());
            msg.put("sound", "default");
            msg.put("title", title == null ? "Yuki" : title);
            msg.put("body", body == null ? "" : body);
            if (data != null && !data.isEmpty()) {
                msg.put("data", data);
            }
            messages.add(msg);
        }
        if (messages.isEmpty()) {
            return;
        }
        try {
            String json = mapper.writeValueAsString(messages);
            HttpRequest.Builder req = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
            if (!accessToken.isBlank()) {
                req.header("Authorization", "Bearer " + accessToken);
            }
            HttpResponse<String> resp = httpClient.send(req.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("Expo push failed with HTTP " + resp.statusCode() + ": " + resp.body());
            }
            log.debug("Sent {} Expo push notifications", messages.size());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Expo push interrupted", ex);
        } catch (Exception ex) {
            throw new IllegalStateException("Expo push delivery error: " + ex.getMessage(), ex);
        }
    }
}
