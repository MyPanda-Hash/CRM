package com.crm.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.ArrayList;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;

    /** 额外允许的来源，逗号分隔；支持通配符如 https://*.trycloudflare.com */
    @org.springframework.beans.factory.annotation.Value("${crm.cors.extra-origins:}")
    private String extraOrigins;

    public SecurityConfig(JwtAuthFilter jwtAuthFilter) {
        this.jwtAuthFilter = jwtAuthFilter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/auth/login").permitAll()
                .requestMatchers("/api/health").permitAll()
                // 头像直链：<img src> 无法带 Authorization 头，
                // 靠「用户id-随机串.扩展名」的文件名不可猜测来保护。
                .requestMatchers(HttpMethod.GET, "/api/profile/avatar/**").permitAll()
                // 公共代码库的演示附件直链：<img>/<video> 带不了 Authorization 头，
                // 靠「短时效 HMAC 签名 + 不可猜 id」保护，签名在 AssetService 里校验。
                .requestMatchers(HttpMethod.GET, "/api/assets/**").permitAll()
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .anyRequest().authenticated())
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        // 同源部署时本不需要 CORS；这里列出的都是开发地址与本机域名。
        // 公网域名（Cloudflare Tunnel / 正式域名）通过配置追加，不写死在代码里。
        List<String> origins = new ArrayList<>(List.of(
                "http://localhost:*", "http://127.0.0.1:*",
                "http://192.168.1.62:*"));   // 局域网访问
        String extra = extraOrigins;
        if (extra != null && !extra.isBlank()) {
            for (String o : extra.split(",")) {
                String t = o.trim();
                if (!t.isEmpty()) origins.add(t);
            }
        }
        cfg.setAllowedOriginPatterns(origins);
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("*"));
        cfg.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}