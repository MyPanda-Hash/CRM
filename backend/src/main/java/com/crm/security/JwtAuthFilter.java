package com.crm.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final AuthUserService authUserService;

    public JwtAuthFilter(JwtService jwtService, AuthUserService authUserService) {
        this.jwtService = jwtService;
        this.authUserService = authUserService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String token = null;
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            token = header.substring(7).trim();
        }
        // DeepSeek 官方 chat-demo 用 x-api-key 头（Anthropic 习惯）带凭证；
        // 它带的是我们签发的 JWT，不是上游模型 key。
        if (token == null) {
            String apiKey = request.getHeader("x-api-key");
            if (apiKey != null && !apiKey.isBlank()) {
                token = apiKey.trim();
            }
        }
        if (token != null && !token.isBlank()) {
            try {
                String username = jwtService.parseUsername(token);
                AuthUser user = authUserService.loadByUsername(username);
                if (user != null) {
                    var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + user.role()));
                    var auth = new UsernamePasswordAuthenticationToken(user, null, authorities);
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }
            } catch (Exception ignored) {
                // token 无效一律当未登录处理，不抛给客户端细节
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(request, response);
    }
}