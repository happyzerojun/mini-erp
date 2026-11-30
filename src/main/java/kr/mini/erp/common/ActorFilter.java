package kr.mini.erp.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** 검증된 토큰의 사용자를 감사 로그의 "누가"로 쓴다. X-Actor 헤더는 더 이상 믿지 않는다. */
public class ActorFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        ActorContext.set(a != null && a.isAuthenticated() && !"anonymousUser".equals(a.getName()) ? a.getName() : "anonymous");
        try {
            chain.doFilter(req, res);
        } finally {
            ActorContext.clear();
        }
    }
}
