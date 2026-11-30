package com.example.khel_club_master_BE.security;

import com.example.khel_club_master_BE.repository.UserRepository;
import com.example.khel_club_master_BE.service.JwtService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    // throttle: at most one DB write per user per minute
    private final ConcurrentHashMap<Long, Instant> lastSeenCache = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            Long userId = jwtService.extractUserId(token);
            if (userId != null && SecurityContextHolder.getContext().getAuthentication() == null) {
                var auth = new UsernamePasswordAuthenticationToken(userId, null, List.of());
                SecurityContextHolder.getContext().setAuthentication(auth);
                updateLastSeen(userId);
            }
        }

        filterChain.doFilter(request, response);
    }

    private void updateLastSeen(Long userId) {
        Instant now = Instant.now();
        Instant last = lastSeenCache.get(userId);
        if (last == null || now.isAfter(last.plusSeconds(60))) {
            lastSeenCache.put(userId, now);
            userRepository.updateLastSeenAt(userId, now);
        }
    }
}
