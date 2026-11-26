package kr.mini.erp.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class ActorFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String actor = req.getHeader("X-Actor");
        ActorContext.set(actor == null || actor.isBlank() ? "anonymous" : actor);
        try {
            chain.doFilter(req, res);
        } finally {
            ActorContext.clear();
        }
    }
}
