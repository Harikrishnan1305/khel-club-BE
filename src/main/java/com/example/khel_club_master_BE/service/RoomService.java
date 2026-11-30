package com.example.khel_club_master_BE.service;

import com.example.khel_club_master_BE.dto.RoomResponse;
import com.example.khel_club_master_BE.entity.*;
import com.example.khel_club_master_BE.exception.AppException;
import com.example.khel_club_master_BE.repository.RoomPlayerRepository;
import com.example.khel_club_master_BE.repository.RoomRepository;
import com.example.khel_club_master_BE.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class RoomService {

    private static final String SAFE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // no 0,O,I,1
    private static final SecureRandom RNG = new SecureRandom();

    private final RoomRepository roomRepo;
    private final RoomPlayerRepository roomPlayerRepo;
    private final UserRepository userRepo;
    private final SimpMessagingTemplate ws;
    private final GameSessionService gameSessionService;

    // ── Validation helpers ──────────────────────────────────────────────────

    private void validateGamePlayers(GameType game, int maxPlayers) {
        boolean valid = switch (game) {
            case CHESS -> maxPlayers == 2;
            case SNAKES, LUDO -> maxPlayers >= 2 && maxPlayers <= 4;
            case CARROM -> maxPlayers == 2 || maxPlayers == 4;
        };
        if (!valid) {
            throw AppException.badRequest(
                    "Invalid maxPlayers for " + game + ". Chess: 2. Snakes/Ludo: 2-4. Carrom: 2 or 4.");
        }
    }

    private String assignTeam(int slot, int maxPlayers) {
        if (maxPlayers <= 2) return null;
        return (slot % 2 == 0) ? "A" : "B";
    }

    private String generateUniqueCode() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder sb = new StringBuilder(6);
            for (int i = 0; i < 6; i++) {
                sb.append(SAFE_CHARS.charAt(RNG.nextInt(SAFE_CHARS.length())));
            }
            String code = sb.toString();
            if (!roomRepo.existsByCode(code)) return code;
        }
        throw AppException.badRequest("Could not generate a unique room code, please try again.");
    }

    // ── Core operations ─────────────────────────────────────────────────────

    @Transactional
    public RoomResponse createRoom(Long userId, GameType game, int maxPlayers) {
        validateGamePlayers(game, maxPlayers);
        User user = userRepo.findById(userId)
                .orElseThrow(() -> AppException.notFound("User not found"));

        // Leave any existing active room
        leaveCurrentRoomIfAny(userId);

        String code = generateUniqueCode();
        Room room = roomRepo.save(Room.builder()
                .code(code)
                .game(game)
                .maxPlayers(maxPlayers)
                .hostUser(user)
                .build());

        // Host auto-joins at slot 0, ready = true
        RoomPlayer rp = RoomPlayer.builder()
                .room(room)
                .user(user)
                .slot(0)
                .team(assignTeam(0, maxPlayers))
                .ready(true)
                .build();
        roomPlayerRepo.save(rp);

        RoomResponse response = buildResponse(room);
        broadcast(room.getCode(), response);
        return response;
    }

    @Transactional
    public RoomResponse joinRoom(Long userId, String code) {
        User user = userRepo.findById(userId)
                .orElseThrow(() -> AppException.notFound("User not found"));
        Room room = roomRepo.findByCode(code.toUpperCase())
                .orElseThrow(() -> AppException.notFound("Room not found"));

        if (room.getStatus() == RoomStatus.STARTED) {
            throw AppException.badRequest("Game already started");
        }
        if (room.getStatus() == RoomStatus.CLOSED) {
            throw AppException.notFound("Room not found");
        }

        int currentCount = roomPlayerRepo.countByRoom(room);
        if (currentCount >= room.getMaxPlayers()) {
            throw AppException.badRequest("Room is full");
        }

        // If already in this room return current state
        var existing = roomPlayerRepo.findByRoomAndUserId(room, userId);
        if (existing.isPresent()) {
            return buildResponse(room);
        }

        // Leave any other active room first
        leaveCurrentRoomIfAny(userId);

        // Assign next free slot
        List<RoomPlayer> current = roomPlayerRepo.findByRoomOrderBySlotAsc(room);
        int slot = findNextSlot(current, room.getMaxPlayers());

        RoomPlayer rp = RoomPlayer.builder()
                .room(room)
                .user(user)
                .slot(slot)
                .team(assignTeam(slot, room.getMaxPlayers()))
                .ready(false)
                .build();
        roomPlayerRepo.save(rp);

        touchActivity(room);
        RoomResponse response = buildResponse(room);
        broadcast(room.getCode(), response);
        return response;
    }

    @Transactional(readOnly = true)
    public RoomResponse getRoom(String code) {
        Room room = roomRepo.findByCode(code.toUpperCase())
                .orElseThrow(() -> AppException.notFound("Room not found"));
        return buildResponse(room);
    }

    @Transactional
    public RoomResponse setReady(Long userId, String code, boolean ready) {
        Room room = roomRepo.findByCode(code.toUpperCase())
                .orElseThrow(() -> AppException.notFound("Room not found"));
        RoomPlayer rp = roomPlayerRepo.findByRoomAndUserId(room, userId)
                .orElseThrow(() -> AppException.badRequest("You are not in this room"));
        rp.setReady(ready);
        roomPlayerRepo.save(rp);
        touchActivity(room);
        RoomResponse response = buildResponse(room);
        broadcast(room.getCode(), response);
        return response;
    }

    @Transactional
    public RoomResponse leaveRoom(Long userId, String code) {
        Room room = roomRepo.findByCode(code.toUpperCase())
                .orElseThrow(() -> AppException.notFound("Room not found"));
        RoomPlayer rp = roomPlayerRepo.findByRoomAndUserId(room, userId)
                .orElseThrow(() -> AppException.badRequest("You are not in this room"));

        // If a game is ACTIVE, trigger forfeit logic before removing from room
        if (room.getStatus() == RoomStatus.STARTED) {
            gameSessionService.handlePlayerLeave(code, userId);
        }

        roomPlayerRepo.delete(rp);

        List<RoomPlayer> remaining = roomPlayerRepo.findByRoomOrderBySlotAsc(room);

        if (remaining.isEmpty()) {
            room.setStatus(RoomStatus.CLOSED);
            roomRepo.save(room);
            RoomResponse response = buildResponse(room);
            broadcast(room.getCode(), response);
            return response;
        }

        // If the host left, hand over to the first remaining player (lowest slot)
        if (room.getHostUser().getId().equals(userId)) {
            User newHost = remaining.get(0).getUser();
            room.setHostUser(newHost);
            // New host auto-becomes ready
            remaining.get(0).setReady(true);
            roomPlayerRepo.save(remaining.get(0));
        }

        touchActivity(room);
        RoomResponse response = buildResponse(room);
        broadcast(room.getCode(), response);
        return response;
    }

    @Transactional
    public RoomResponse startGame(Long userId, String code) {
        Room room = roomRepo.findByCode(code.toUpperCase())
                .orElseThrow(() -> AppException.notFound("Room not found"));

        if (!room.getHostUser().getId().equals(userId)) {
            throw AppException.badRequest("Only the host can start the game");
        }
        if (room.getStatus() != RoomStatus.WAITING) {
            throw AppException.badRequest("Room is not in WAITING state");
        }

        List<RoomPlayer> players = roomPlayerRepo.findByRoomOrderBySlotAsc(room);
        if (players.size() < 2) {
            throw AppException.badRequest("At least 2 players are required to start");
        }
        boolean allReady = players.stream().allMatch(RoomPlayer::isReady);
        if (!allReady) {
            throw AppException.badRequest("All players must be ready before starting");
        }

        room.setStatus(RoomStatus.STARTED);
        touchActivity(room);
        RoomResponse response = buildResponse(room);
        broadcast(room.getCode(), response);

        // Create a server-authoritative game session (Snakes supported; others skipped gracefully)
        try {
            gameSessionService.createSession(room.getCode());
        } catch (Exception e) {
            log.warn("[ROOM] Game session creation skipped room={} game={}: {}",
                    room.getCode(), room.getGame(), e.getMessage());
        }

        return response;
    }

    // ── Internal helpers ────────────────────────────────────────────────────

    private void leaveCurrentRoomIfAny(Long userId) {
        List<RoomPlayer> memberships = roomPlayerRepo.findActiveRoomMemberships(userId);
        for (RoomPlayer membership : memberships) {
            leaveRoom(userId, membership.getRoom().getCode());
        }
    }

    private int findNextSlot(List<RoomPlayer> current, int maxPlayers) {
        boolean[] occupied = new boolean[maxPlayers];
        for (RoomPlayer rp : current) {
            if (rp.getSlot() < maxPlayers) occupied[rp.getSlot()] = true;
        }
        for (int i = 0; i < maxPlayers; i++) {
            if (!occupied[i]) return i;
        }
        return current.size(); // fallback (should not happen after capacity check)
    }

    private void touchActivity(Room room) {
        room.setLastActivityAt(Instant.now());
        roomRepo.save(room);
    }

    private void broadcast(String code, RoomResponse payload) {
        ws.convertAndSend("/topic/rooms/" + code, payload);
    }

    // ── DTO builder ─────────────────────────────────────────────────────────

    private RoomResponse buildResponse(Room room) {
        List<RoomPlayer> players = roomPlayerRepo.findByRoomOrderBySlotAsc(room);
        List<RoomResponse.RoomPlayerResponse> playerDtos = players.stream()
                .map(rp -> new RoomResponse.RoomPlayerResponse(
                        rp.getUser().getId(),
                        rp.getUser().getName(),
                        rp.getUser().getUsername(),
                        rp.getUser().getAvatarId(),
                        rp.getUser().getPhotoUrl(),
                        rp.getSlot(),
                        rp.getTeam(),
                        rp.isReady(),
                        rp.getUser().getId().equals(room.getHostUser().getId())
                ))
                .toList();

        return new RoomResponse(
                room.getId(),
                room.getCode(),
                room.getGame(),
                room.getMaxPlayers(),
                room.getHostUser().getId(),
                room.getStatus(),
                room.getCreatedAt(),
                room.getLastActivityAt(),
                playerDtos
        );
    }

    // ── Matchmaking helpers (called by MatchmakingService) ───────────────────

    /**
     * Creates a room for matchmaking.
     * Does NOT call leaveCurrentRoomIfAny — the matchmaking service already
     * ensures the user is not in a room before queueing.
     */
    @Transactional
    public RoomResponse createRoomForMatchmaking(Long userId, GameType game, int maxPlayers) {
        validateGamePlayers(game, maxPlayers);
        User user = userRepo.findById(userId)
                .orElseThrow(() -> AppException.notFound("User not found"));

        String code = generateUniqueCode();
        Room room = roomRepo.save(Room.builder()
                .code(code)
                .game(game)
                .maxPlayers(maxPlayers)
                .hostUser(user)
                .build());

        RoomPlayer rp = RoomPlayer.builder()
                .room(room)
                .user(user)
                .slot(0)
                .team(assignTeam(0, maxPlayers))
                .ready(true)
                .build();
        roomPlayerRepo.save(rp);

        return buildResponse(room);
    }

    /**
     * Joins a matchmaking room (skips capacity check — service guarantees slot availability).
     * Sets ready=true immediately.
     */
    @Transactional
    public RoomResponse joinRoomForMatchmaking(Long userId, String code) {
        User user = userRepo.findById(userId)
                .orElseThrow(() -> AppException.notFound("User not found"));
        Room room = roomRepo.findByCode(code.toUpperCase())
                .orElseThrow(() -> AppException.notFound("Room not found"));

        List<RoomPlayer> current = roomPlayerRepo.findByRoomOrderBySlotAsc(room);
        int slot = findNextSlot(current, room.getMaxPlayers());

        RoomPlayer rp = RoomPlayer.builder()
                .room(room)
                .user(user)
                .slot(slot)
                .team(assignTeam(slot, room.getMaxPlayers()))
                .ready(true) // matchmaking players are pre-ready
                .build();
        roomPlayerRepo.save(rp);

        touchActivity(room);
        return buildResponse(room);
    }

    /** Starts a matchmaking room (all players guaranteed ready by construction). */
    @Transactional
    public RoomResponse startRoomForMatchmaking(Long hostId, String code) {
        Room room = roomRepo.findByCode(code.toUpperCase())
                .orElseThrow(() -> AppException.notFound("Room not found"));
        room.setStatus(RoomStatus.STARTED);
        touchActivity(room);
        RoomResponse response = buildResponse(room);
        broadcast(room.getCode(), response);

        // Create game session for server-authoritative games
        try {
            gameSessionService.createSession(room.getCode());
        } catch (Exception e) {
            log.warn("[ROOM] Matchmaking game session creation skipped room={} game={}: {}",
                    room.getCode(), room.getGame(), e.getMessage());
        }

        return response;
    }

    // ── Scheduled cleanup ────────────────────────────────────────────────────

    /** Close WAITING rooms with no activity for 2 hours. Runs every 30 minutes. */
    @Scheduled(fixedDelay = 30 * 60 * 1000)
    @Transactional
    public void closeInactiveRooms() {
        Instant cutoff = Instant.now().minusSeconds(2 * 60 * 60);
        int closed = roomRepo.closeInactiveRooms(cutoff);
        if (closed > 0) {
            log.info("Closed {} inactive room(s) with no activity since {}", closed, cutoff);
        }
    }
}
