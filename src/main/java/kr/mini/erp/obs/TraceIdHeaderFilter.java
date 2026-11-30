package kr.mini.erp.obs;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 응답 헤더 X-Trace-Id 로 traceId 를 돌려준다. 클라이언트가 이 값으로 로그를 바로 찾는다. */
@Component
public class TraceIdHeaderFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(TraceIdHeaderFilter.class);
    private static final long SLOW_MS = 100;
    private final Tracer tracer;

    public TraceIdHeaderFilter(Tracer tracer) { this.tracer = tracer; }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Span span = tracer.currentSpan();
        if (span != null) res.setHeader("X-Trace-Id", span.context().traceId());
        long t0 = System.nanoTime();
        try {
            chain.doFilter(req, res);
        } finally {
            long ms = (System.nanoTime() - t0) / 1_000_000;
            int status = res.getStatus();
            if (status >= 400 || ms >= SLOW_MS) {
                MDC.put("http.method", req.getMethod());
                MDC.put("http.path", req.getRequestURI());
                MDC.put("http.status", String.valueOf(status));
                MDC.put("http.ms", String.valueOf(ms));
                try {
                    if (status >= 500) log.error("요청 실패 {} {} {} {}ms", req.getMethod(), req.getRequestURI(), status, ms);
                    else log.warn("느리거나 거절된 요청 {} {} {} {}ms", req.getMethod(), req.getRequestURI(), status, ms);
                } finally {
                    MDC.remove("http.method"); MDC.remove("http.path"); MDC.remove("http.status"); MDC.remove("http.ms");
                }
            }
        }
    }
}
