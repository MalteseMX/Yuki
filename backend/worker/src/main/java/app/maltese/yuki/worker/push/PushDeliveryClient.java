package app.maltese.yuki.worker.push;

import java.util.List;
import java.util.Map;

public interface PushDeliveryClient {

    void sendBatch(List<String> pushTokens, String title, String body, Map<String, Object> data);

    static PushDeliveryClient noop() {
        return (tokens, title, body, data) -> {
        };
    }
}
