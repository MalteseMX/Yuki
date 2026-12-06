package app.maltese.yuki.api.web;

import jakarta.servlet.http.HttpServletRequest;

import java.util.UUID;

public final class RequestId {

    public static final String HEADER = "X-Request-Id";
    public static final String ATTRIBUTE = "yuki.requestId";

    private RequestId() {
    }

    public static String from(HttpServletRequest request) {
        Object attr = request.getAttribute(ATTRIBUTE);
        if (attr instanceof String s && !s.isBlank()) {
            return s;
        }
        return "req_" + UUID.randomUUID().toString().replace("-", "");
    }
}
