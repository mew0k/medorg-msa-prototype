package ru.nir.medorg.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Сквозные функции шлюза для всех маршрутов /api/**:
 * проверка входа в одной точке и идентификатор трассировки, который дальше идёт по цепочке сервисов.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class EntryFilter extends OncePerRequestFilter {

    static final String TOKEN_HEADER = "X-Auth-Token";
    static final String TRACE_HEADER = "X-Trace-Id";

    private final String token;

    public EntryFilter(@Value("${gateway.token}") String token) {
        this.token = token;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!isAuthorized(request.getHeader(TOKEN_HEADER), token)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"error\":\"unauthorized\"}");
            return;
        }
        String trace = traceId(request.getHeader(TRACE_HEADER));
        response.setHeader(TRACE_HEADER, trace);
        chain.doFilter(new TraceRequest(request, trace), response);
    }

    static boolean isAuthorized(String presented, String expected) {
        return presented != null && !presented.isBlank() && presented.equals(expected);
    }

    static String traceId(String incoming) {
        return incoming == null || incoming.isBlank() ? UUID.randomUUID().toString() : incoming;
    }

    /** Запрос с гарантированным заголовком трассировки. */
    private static final class TraceRequest extends HttpServletRequestWrapper {

        private final String trace;

        TraceRequest(HttpServletRequest request, String trace) {
            super(request);
            this.trace = trace;
        }

        @Override
        public String getHeader(String name) {
            return TRACE_HEADER.equalsIgnoreCase(name) ? trace : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return TRACE_HEADER.equalsIgnoreCase(name)
                    ? Collections.enumeration(List.of(trace)) : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            List<String> names = new ArrayList<>(Collections.list(super.getHeaderNames()));
            if (names.stream().noneMatch(TRACE_HEADER::equalsIgnoreCase)) {
                names.add(TRACE_HEADER);
            }
            return Collections.enumeration(names);
        }
    }
}
