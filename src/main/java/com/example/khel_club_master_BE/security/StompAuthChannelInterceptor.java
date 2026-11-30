package com.example.khel_club_master_BE.security;

import com.example.khel_club_master_BE.repository.RoomPlayerRepository;
import com.example.khel_club_master_BE.repository.RoomRepository;
import com.example.khel_club_master_BE.service.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.security.Principal;

/**
 * Authenticates STOMP CONNECT frames using the JWT from the
 * "Authorization" native header (or falls back to "token").
 * Validates SUBSCRIBE frames to ensure the user is a member of the room.
 */
@Component
@RequiredArgsConstructor
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private final JwtService jwtService;
    private final RoomRepository roomRepository;
    private final RoomPlayerRepository roomPlayerRepository;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor =
                MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

        if (accessor == null) return message;

        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            String token = extractToken(accessor);
            Long userId = token != null ? jwtService.extractUserId(token) : null;
            if (userId == null) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Invalid or missing JWT in CONNECT frame");
            }
            accessor.setUser(new StompPrincipal(userId));
        }

        if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            String destination = accessor.getDestination();
            Principal principal = accessor.getUser();

            if (destination == null) return message;

            // /user/queue/matchmaking — authenticated user subscribing to their own queue
            if (destination.startsWith("/user/") || destination.startsWith("/queue/")) {
                if (!(principal instanceof StompPrincipal)) {
                    throw new org.springframework.security.access.AccessDeniedException("Not authenticated");
                }
                return message; // principal is set; allowed
            }

            // /topic/rooms/{code} — only room members may subscribe
            if (destination.startsWith("/topic/rooms/")) {
                String code = destination.substring("/topic/rooms/".length());
                if (principal instanceof StompPrincipal sp) {
                    var roomOpt = roomRepository.findByCode(code);
                    if (roomOpt.isEmpty() ||
                        !roomPlayerRepository.existsByRoomAndUserId(roomOpt.get(), sp.userId())) {
                        throw new org.springframework.security.access.AccessDeniedException(
                                "You are not a member of room " + code);
                    }
                } else {
                    throw new org.springframework.security.access.AccessDeniedException("Not authenticated");
                }
            }

            // /topic/games/{code} — only room members may subscribe (same membership check)
            if (destination.startsWith("/topic/games/")) {
                String code = destination.substring("/topic/games/".length());
                if (principal instanceof StompPrincipal sp) {
                    var roomOpt = roomRepository.findByCode(code);
                    if (roomOpt.isEmpty() ||
                        !roomPlayerRepository.existsByRoomAndUserId(roomOpt.get(), sp.userId())) {
                        throw new org.springframework.security.access.AccessDeniedException(
                                "You are not a member of game room " + code);
                    }
                } else {
                    throw new org.springframework.security.access.AccessDeniedException("Not authenticated");
                }
            }
        }

        return message;
    }

    private String extractToken(StompHeaderAccessor accessor) {
        // Try "Authorization: Bearer <token>"
        String auth = accessor.getFirstNativeHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7);
        }
        // Fallback: "token" header
        return accessor.getFirstNativeHeader("token");
    }

    /** Minimal Principal that wraps a userId. */
    record StompPrincipal(Long userId) implements Principal {
        @Override public String getName() { return String.valueOf(userId); }
    }
}
