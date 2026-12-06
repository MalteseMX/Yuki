package app.maltese.yuki.api.web;

import app.maltese.yuki.common.logging.LogContext;
import app.maltese.yuki.common.logging.LogFields;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class RequestIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String inbound = request.getHeader(RequestId.HEADER);
        String requestId = (inbound != null && !inbound.isBlank() && inbound.length() <= 64)
                ? inbound.trim()
                : "req_" + UUID.randomUUID().toString().replace("-", "");
        request.setAttribute(RequestId.ATTRIBUTE, requestId);
        response.setHeader(RequestId.HEADER, requestId);
        try (LogContext ignored = LogContext.open(LogFields.REQUEST_ID, requestId)) {
            filterChain.doFilter(request, response);
        }
    }
}
