package com.captus.api.domain.collection.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableConfigurationProperties(ClipWorkerProperties.class)
public class ClipWorkerSecurityConfig {

    public static final String TOKEN_HEADER = "X-Captus-Worker-Token";

    @Bean
    @Order(2)
    SecurityFilterChain clipWorkerSecurityFilterChain(
            HttpSecurity http, ClipWorkerProperties properties) throws Exception {
        return http.securityMatcher("/internal/clip-jobs/**")
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(
                        new InternalTokenFilter(properties), AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(requests -> requests.anyRequest().hasRole("CLIP_WORKER"))
                .build();
    }

    private static final class InternalTokenFilter extends OncePerRequestFilter {
        private final byte[] expected;

        private InternalTokenFilter(ClipWorkerProperties properties) {
            expected = properties.internalToken().getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(
                HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String supplied = request.getHeader(TOKEN_HEADER);
            if (expected.length == 0
                    || supplied == null
                    || supplied.length() > 256
                    || !MessageDigest.isEqual(
                            expected, supplied.getBytes(StandardCharsets.UTF_8))) {
                response.setStatus(expected.length == 0 ? 503 : 401);
                response.setContentType("application/json");
                response.setHeader("Cache-Control", "no-store");
                response.getWriter().write("{\"code\":\"CLIP_WORKER_UNAUTHORIZED\"}");
                return;
            }
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(
                            "clip-worker",
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_CLIP_WORKER"))));
            SecurityContextHolder.setContext(context);
            try {
                chain.doFilter(request, response);
            } finally {
                SecurityContextHolder.clearContext();
            }
        }
    }
}
