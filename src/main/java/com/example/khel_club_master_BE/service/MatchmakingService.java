package com.example.khel_club_master_BE.service;

import com.example.khel_club_master_BE.dto.MatchmakingStatusResponse;
import com.example.khel_club_master_BE.entity.GameType;
import com.example.khel_club_master_BE.entity.RoomStatus;
import com.example.khel_club_master_BE.entity.User;
import com.example.khel_club_master_BE.exception.AppException;
import com.example.khel_club_master_BE.repository.RoomPlayerRepository;
import com.example.khel_club_master_BE.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * In-memory matchmaking service.
 * NOTE: single-server only — this will not work across multiple JVM instances.
 * For horizontal scaling, replace the in-memory queues with a Redis sorted-set queue.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MatchmakingService {

    // ── Constants ──────────────────────────────────────────────────────────────
    @Value("${app.matchmaking.timeout-seconds:45}")
    private long timeoutSeconds = 45L;

    @Value("${app.matchmaking.stale-seconds:30}")
    private long staleSeconds = 30L;

    private static final long INITIAL_WINDOW     = 300L;  // ±300 points initial skill window
    private static final long WINDOW_GROWTH      = 200L;  // widen by 200 every 5 s
    private static final long WINDOW_GROWTH_STEP = 5L;    // growth step in seconds
    // After 20 s the window becomes open (match anyone)
    private static final long OPEN_AFTER_SECONDS = 20L;

    // ── Queue state ────────────────────────────────────────────────────────────
    public enum State { IDLE, SEARCHING, MATCHED, TIMED_OUT }

    /** One entry per searching user. */
    record QueueEntry(
            Long userId,
            GameType game,
            int players,          // desired maxPlayers
            long points,          // snapshot of user.points at join time
            Instant joinedAt
    ) {}

    record UserState(
            State state,
            Instant joinedAt,     // when SEARCHING started
            String roomCode       // set when MATCHED
    ) {}

    /**
     * Global lock guards all mutations to queueEntries and userStates.
     * Using a single lock is safe and simple; contention is low (a few hundred RPS at most).
     */
    private final ReentrantLock lock = new ReentrantLock();

    /** Canonical queue per (game, maxPlayers) key. Access only while holding lock. */
    private final Map<String, List<QueueEntry>> queues = new HashMap<>();

    /** Per-user tracking. Access only while holding lock. */
    private final Map<Long, UserState> userStates = new ConcurrentHashMap<>();

    /** Tracks last activity per user to detect stale clients. */
    private final Map<Long, Instant> lastActiveAt = new ConcurrentHashMap<>();

    private final RoomService roomService;
    private final RoomPlayerRepository roomPlayerRepo;
    private final UserRepository userRepo;
    private final SimpMessagingTemplate ws;

    // ── Public API ─────────────────────────────────────────────────────────────

    public MatchmakingStatusResponse join(Long userId, GameType game, int players) {
        validateGamePlayers(game, players);

        // Block if the user is already in an active (non-closed) room
        boolean inRoom = !roomPlayerRepo.findActiveRoomMemberships(userId).isEmpty();
        if (inRoom) {
            throw AppException.badRequest("Leave your current room first");
        }

        lock.lock();
        try {
            UserState current = userStates.get(userId);
            if (current != null && current.state() == State.SEARCHING) {
                // Already searching — idempotent
                return toStatus(userId, current);
            }

            // Snapshot user points for skill window
            long points = userRepo.findById(userId).map(User::getPoints).orElse(0L);

            QueueEntry entry = new QueueEntry(userId, game, players, points, Instant.now());
            String key = queueKey(game, players);
            queues.computeIfAbsent(key, k -> new ArrayList<>()).add(entry);
            userStates.put(userId, new UserState(State.SEARCHING, Instant.now(), null));
            lastActiveAt.put(userId, Instant.now());

            log.info("[MM] user={} joined queue game={} players={}", userId, game, players);
            return toStatus(userId, userStates.get(userId));
        } finally {
            lock.unlock();
        }
    }

    public MatchmakingStatusResponse cancel(Long userId) {
        lock.lock();
        try {
            removeFromQueue(userId);
            lastActiveAt.remove(userId);
            userStates.put(userId, new UserState(State.IDLE, null, null));
            return toStatus(userId, userStates.get(userId));
        } finally {
            lock.unlock();
        }
    }

    public MatchmakingStatusResponse getStatus(Long userId) {
        lastActiveAt.put(userId, Instant.now());
        UserState st = userStates.getOrDefault(userId, new UserState(State.IDLE, null, null));
        return toStatus(userId, st);
    }

    // ── Scheduled job ─────────────────────────────────────────────────────────

    /**
     * Runs every 2 seconds.
     * 1. Remove timed-out and stale entries.
     * 2. Attempt to form matches per queue.
     */
    @Scheduled(fixedDelay = 2000)
    public void tick() {
        lock.lock();
        try {
            Instant now = Instant.now();
            evictStaleAndTimedOut(now);
            tryMatchAll(now);
        } finally {
            lock.unlock();
        }
    }

    // ── Internal helpers ───────────────────────────────────────────────────────

    private void evictStaleAndTimedOut(Instant now) {
        queues.forEach((key, entries) ->
                entries.removeIf(entry -> {
                    long elapsedSec = now.getEpochSecond() - entry.joinedAt().getEpochSecond();

                    // Timeout
                    if (elapsedSec >= timeoutSeconds) {
                        userStates.put(entry.userId(),
                                new UserState(State.TIMED_OUT, entry.joinedAt(), null));
                        pushToUser(entry.userId(), new MatchmakingStatusResponse(
                                State.TIMED_OUT.name(), elapsedSec, null));
                        log.info("[MM] user={} timed out after {}s", entry.userId(), elapsedSec);
                        return true;
                    }

                    // Stale (no activity for > staleSeconds)
                    Instant lastSeen = lastActiveAt.get(entry.userId());
                    if (lastSeen == null) {
                        lastSeen = userRepo.findById(entry.userId())
                                .map(User::getLastSeenAt)
                                .orElse(entry.joinedAt());
                    }
                    if (now.getEpochSecond() - lastSeen.getEpochSecond() > staleSeconds) {
                        userStates.put(entry.userId(),
                                new UserState(State.IDLE, null, null));
                        log.info("[MM] user={} evicted (stale inactivity > {}s)", entry.userId(), staleSeconds);
                        return true;
                    }

                    return false;
                })
        );
    }

    private void tryMatchAll(Instant now) {
        queues.forEach((key, entries) -> {
            if (entries.size() < 2) return;

            // Parse maxPlayers from key
            int maxPlayers = Integer.parseInt(key.split(":")[1]);

            // Sort by join time (oldest first)
            entries.sort(Comparator.comparing(QueueEntry::joinedAt));

            // Greedy skill-window matching: for each head, find enough compatible players
            outer:
            while (entries.size() >= maxPlayers) {
                QueueEntry head = entries.get(0);
                long headElapsed = now.getEpochSecond() - head.joinedAt().getEpochSecond();
                long window = skillWindow(headElapsed);

                List<QueueEntry> group = new ArrayList<>();
                group.add(head);

                for (int i = 1; i < entries.size() && group.size() < maxPlayers; i++) {
                    QueueEntry candidate = entries.get(i);
                    if (window < 0 || Math.abs(candidate.points() - head.points()) <= window) {
                        group.add(candidate);
                    }
                }

                if (group.size() < maxPlayers) break outer; // not enough compatible players

                // Form the match
                formMatch(head.game(), maxPlayers, group);
                entries.removeAll(group);
            }
        });
    }

    /**
     * Skill window in points. Returns -1 when open (match anyone).
     */
    private long skillWindow(long elapsedSeconds) {
        if (elapsedSeconds >= OPEN_AFTER_SECONDS) return -1;
        long steps = elapsedSeconds / WINDOW_GROWTH_STEP;
        return INITIAL_WINDOW + steps * WINDOW_GROWTH;
    }

    private void formMatch(GameType game, int maxPlayers, List<QueueEntry> group) {
        // Host = first player (longest in queue)
        Long hostId = group.get(0).userId();

        try {
            // Create room via RoomService (host auto-joins at slot 0, ready=true, WAITING)
            var room = roomService.createRoomForMatchmaking(hostId, game, maxPlayers);
            String code = room.code();

            // Join all other players and mark ready
            for (int i = 1; i < group.size(); i++) {
                roomService.joinRoomForMatchmaking(group.get(i).userId(), code);
            }

            // Start the room immediately (all slots ready after matchmaking join)
            roomService.startRoomForMatchmaking(hostId, code);

            // Update state and push STOMP notification for all matched users
            for (QueueEntry entry : group) {
                long elapsed = Instant.now().getEpochSecond() - entry.joinedAt().getEpochSecond();
                UserState matched = new UserState(State.MATCHED, entry.joinedAt(), code);
                userStates.put(entry.userId(), matched);
                pushToUser(entry.userId(), new MatchmakingStatusResponse(
                        State.MATCHED.name(), elapsed, code));
                log.info("[MM] user={} MATCHED -> room={}", entry.userId(), code);
            }

        } catch (Exception e) {
            log.error("[MM] Failed to form match for group {}: {}", group, e.getMessage(), e);
            // On failure, re-queue all players
            group.forEach(entry -> userStates.put(entry.userId(),
                    new UserState(State.TIMED_OUT, entry.joinedAt(), null)));
        }
    }

    private void pushToUser(Long userId, MatchmakingStatusResponse payload) {
        try {
            // /user/queue/matchmaking — delivered only to that STOMP session
            ws.convertAndSendToUser(String.valueOf(userId), "/queue/matchmaking", payload);
        } catch (Exception e) {
            log.debug("[MM] STOMP push failed for user={}: {}", userId, e.getMessage());
        }
    }

    /** Remove a user from whatever queue they may be in. */
    private void removeFromQueue(Long userId) {
        queues.forEach((key, entries) ->
                entries.removeIf(e -> e.userId().equals(userId)));
    }

    private MatchmakingStatusResponse toStatus(Long userId, UserState st) {
        long elapsed = (st.joinedAt() != null)
                ? Instant.now().getEpochSecond() - st.joinedAt().getEpochSecond()
                : 0L;
        return new MatchmakingStatusResponse(st.state().name(), elapsed, st.roomCode());
    }

    private static String queueKey(GameType game, int players) {
        return game.name() + ":" + players;
    }

    private static void validateGamePlayers(GameType game, int players) {
        boolean valid = switch (game) {
            case CHESS -> players == 2;
            case SNAKES, LUDO -> players >= 2 && players <= 4;
            case CARROM -> players == 2 || players == 4;
        };
        if (!valid) {
            throw AppException.badRequest(
                    "Invalid players for " + game + ". Chess: 2. Snakes/Ludo: 2-4. Carrom: 2 or 4.");
        }
    }
}
