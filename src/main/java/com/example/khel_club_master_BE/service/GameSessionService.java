package com.example.khel_club_master_BE.service;

import com.example.khel_club_master_BE.dto.GameStateResponse;
import com.example.khel_club_master_BE.dto.GameActionRequest;
import com.example.khel_club_master_BE.engine.ChessEngine;
import com.example.khel_club_master_BE.engine.GameEngine;
import com.example.khel_club_master_BE.engine.GameEngine.ActionResult;
import com.example.khel_club_master_BE.engine.GameEngine.GameEvent;
import com.example.khel_club_master_BE.engine.GameEngine.SessionPlayer;
import com.example.khel_club_master_BE.engine.LudoEngine;
import com.example.khel_club_master_BE.engine.SnakesEngine;
import com.example.khel_club_master_BE.entity.*;
import com.example.khel_club_master_BE.exception.AppException;
import com.example.khel_club_master_BE.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Server-authoritative game session service.
 * Manages the full lifecycle: session creation → actions → forfeit → finish → rewards.
 * Supports Snakes & Ladders, Ludo, and Chess.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class GameSessionService {

    private static final int TURN_TIMEOUT_SECONDS = 30;
    private static final int MAX_AUTO_PLAYS = 3;      // forfeit after 3 consecutive auto-rolls/plays
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Clock clock = Clock.systemUTC();

    public void setClock(Clock clock) {
        this.clock = clock;
    }

    // Per-session lock map so concurrent requests are serialised per game, not globally.
    private final ConcurrentHashMap<String, ReentrantLock> sessionLocks = new ConcurrentHashMap<>();

    private final GameSessionRepository sessionRepo;
    private final RoomRepository roomRepo;
    private final RoomPlayerRepository roomPlayerRepo;
    private final UserRepository userRepo;
    private final MatchRepository matchRepo;
    private final MatchPlayerRepository matchPlayerRepo;
    private final SimpMessagingTemplate ws;

    // Reward table (mirrors MatchService)
    private static final Map<GameType, int[]> WIN_REWARDS = Map.of(
            GameType.SNAKES, new int[]{50, 20},
            GameType.LUDO,   new int[]{60, 25},
            GameType.CHESS,  new int[]{70, 30},
            GameType.CARROM, new int[]{70, 30}
    );

    // ── Session creation ─────────────────────────────────────────────────────

    /**
     * Called by RoomService.startGame and MatchmakingService.formMatch when a room becomes STARTED.
     * Idempotent: if a session already exists for this room it is returned unchanged.
     */
    @Transactional
    public GameStateResponse createSession(String roomCode) {
        // Idempotency guard
        var existing = sessionRepo.findByRoomCode(roomCode.toUpperCase());
        if (existing.isPresent()) {
            return buildResponse(existing.get(), null);
        }

        Room room = roomRepo.findByCode(roomCode.toUpperCase())
                .orElseThrow(() -> AppException.notFound("Room not found"));

        List<RoomPlayer> roomPlayers = roomPlayerRepo.findByRoomOrderBySlotAsc(room);
        List<SessionPlayer> sessionPlayers = roomPlayers.stream()
                .map(rp -> new SessionPlayer(
                        rp.getSlot(),
                        rp.getUser().getId(),
                        rp.getUser().getName(),
                        rp.getUser().getAvatarId()))
                .toList();

        GameEngine engine = engineFor(room.getGame());
        Object state = engine.initialState(sessionPlayers);
        String stateJson = SnakesEngine.toJson(state);

        int startingPlayerIndex = 0;
        Instant startingDeadline = Instant.now().plusSeconds(TURN_TIMEOUT_SECONDS);
        if (state instanceof ChessEngine.ChessState cs) {
            startingPlayerIndex = cs.whiteSlot;
            startingDeadline = Instant.ofEpochMilli(clock.millis() + cs.whiteRemainingMs);
        }

        GameSession session = GameSession.builder()
                .roomCode(roomCode.toUpperCase())
                .game(room.getGame())
                .stateJson(stateJson)
                .currentPlayerIndex(startingPlayerIndex)
                .turnDeadline(startingDeadline)
                .build();
        session = sessionRepo.save(session);

        log.info("[GAME] Session created for room={} game={}", roomCode, room.getGame());
        GameStateResponse response = buildResponse(session, null);
        broadcast(roomCode, response);
        return response;
    }

    // ── REST action handler ──────────────────────────────────────────────────

    /**
     * Processes a player action (ROLL or MOVE). Checks membership, turn order, version.
     * Serialises per-session using a ReentrantLock.
     */
    public GameStateResponse handleAction(Long userId, String roomCode, GameActionRequest req) {
        String code = roomCode.toUpperCase();
        ReentrantLock lock = sessionLocks.computeIfAbsent(code, k -> new ReentrantLock());
        lock.lock();
        try {
            return handleActionLocked(userId, code, req);
        } finally {
            lock.unlock();
        }
    }

    @Transactional
    protected GameStateResponse handleActionLocked(Long userId, String code, GameActionRequest req) {
        GameSession session = requireActiveSession(code);

        // Membership check
        Room room = roomRepo.findByCode(code)
                .orElseThrow(() -> AppException.notFound("Room not found"));
        boolean isMember = roomPlayerRepo.findByRoomAndUserId(room, userId).isPresent();
        if (!isMember) {
            throw AppException.badRequest("You are not a member of this room");
        }

        // Version check (optimistic concurrency)
        if (req.expectedVersion() != session.getVersion()) {
            throw AppException.conflict("Stale version: expected " + session.getVersion()
                    + " but client sent " + req.expectedVersion());
        }

        // Turn check — find which playerIndex maps to this userId
        List<RoomPlayer> roomPlayers = roomPlayerRepo.findByRoomOrderBySlotAsc(room);
        int playerIndex = findPlayerIndex(roomPlayers, userId);
        if (playerIndex == -1) {
            throw AppException.badRequest("You are not a player in this session");
        }

        if (session.getGame() == GameType.SNAKES) {
            if (playerIndex != session.getCurrentPlayerIndex()) {
                throw AppException.badRequest("Not your turn");
            }
            SnakesEngine engine = new SnakesEngine();
            SnakesEngine.SnakesState state = engine.deserialise(session.getStateJson());
            if (state.forfeited[playerIndex]) {
                throw AppException.badRequest("You have forfeited this game");
            }

            Map<String, Object> actionMap = Map.of("type", req.type().toUpperCase());
            ActionResult result;
            try {
                result = engine.applyAction(session.getStateJson(), playerIndex, actionMap);
            } catch (IllegalArgumentException e) {
                throw AppException.badRequest(e.getMessage());
            }

            GameEvent event = result.events().get(0);
            SnakesEngine.SnakesState newState = (SnakesEngine.SnakesState) result.newState();
            newState.consecutiveAutoPlays[playerIndex] = 0;

            int nextPlayer = computeNextPlayer(newState.forfeited, playerIndex, event.extraTurn(), roomPlayers.size());
            session.setCurrentPlayerIndex(nextPlayer);
            session.setStateJson(engine.serialise(newState));
            session.setVersion(session.getVersion() + 1);
            session.setTurnDeadline(Instant.now().plusSeconds(TURN_TIMEOUT_SECONDS));

            if (event.winner() != null) {
                finishGame(session, event.winner(), roomPlayers);
            } else {
                sessionRepo.save(session);
            }

            GameStateResponse response = buildResponse(session, event);
            broadcast(code, response);
            return response;

        } else if (session.getGame() == GameType.LUDO) {
            if (playerIndex != session.getCurrentPlayerIndex()) {
                throw AppException.badRequest("Not your turn");
            }
            LudoEngine engine = new LudoEngine();
            LudoEngine.LudoState state = engine.deserialise(session.getStateJson());
            if (state.forfeited[playerIndex]) {
                throw AppException.badRequest("You have forfeited this game");
            }

            Map<String, Object> actionMap = new HashMap<>();
            actionMap.put("type", req.type().toUpperCase());
            if (req.tokenId() != null) {
                actionMap.put("tokenId", req.tokenId());
            }

            ActionResult result;
            try {
                result = engine.applyAction(session.getStateJson(), playerIndex, actionMap);
            } catch (IllegalArgumentException e) {
                throw AppException.badRequest(e.getMessage());
            }

            GameEvent event = result.events().get(0);
            LudoEngine.LudoState newState = (LudoEngine.LudoState) result.newState();
            newState.consecutiveAutoPlays[playerIndex] = 0;

            boolean keepTurn = event.extraTurn() || "SELECT".equals(newState.phase);
            int nextPlayer = computeNextPlayer(newState.forfeited, playerIndex, keepTurn, roomPlayers.size());
            session.setCurrentPlayerIndex(nextPlayer);
            session.setStateJson(engine.serialise(newState));
            session.setVersion(session.getVersion() + 1);
            session.setTurnDeadline(Instant.now().plusSeconds(TURN_TIMEOUT_SECONDS));

            if (event.winner() != null) {
                finishGame(session, event.winner(), roomPlayers);
            } else {
                sessionRepo.save(session);
            }

            GameStateResponse response = buildResponse(session, event);
            broadcast(code, response);
            return response;

        } else if (session.getGame() == GameType.CHESS) {
            ChessEngine engine = new ChessEngine();
            ChessEngine.ChessState state = engine.deserialise(session.getStateJson());
            if (state.forfeited[playerIndex]) {
                throw AppException.badRequest("You have forfeited this game");
            }
            if ("MOVE".equalsIgnoreCase(req.type()) && playerIndex != session.getCurrentPlayerIndex()) {
                throw AppException.badRequest("Not your turn");
            }

            Map<String, Object> actionMap = new HashMap<>();
            actionMap.put("type", req.type().toUpperCase());
            if (req.from() != null) actionMap.put("from", req.from());
            if (req.to() != null) actionMap.put("to", req.to());
            if (req.promotion() != null) actionMap.put("promotion", req.promotion());
            actionMap.put("currentTimeMs", clock.millis());

            ActionResult result;
            try {
                result = engine.applyAction(session.getStateJson(), playerIndex, actionMap);
            } catch (IllegalArgumentException e) {
                throw AppException.badRequest(e.getMessage());
            }

            GameEvent event = result.events().get(0);
            ChessEngine.ChessState newState = (ChessEngine.ChessState) result.newState();

            if (newState.isDraw) {
                session.setStateJson(engine.serialise(newState));
                session.setVersion(session.getVersion() + 1);
                finishGameDraw(session, roomPlayers);
            } else if (event.winner() != null) {
                session.setStateJson(engine.serialise(newState));
                session.setVersion(session.getVersion() + 1);
                finishGame(session, event.winner(), roomPlayers);
            } else {
                int nextPlayer = ("MOVE".equalsIgnoreCase(req.type()))
                        ? (1 - session.getCurrentPlayerIndex())
                        : session.getCurrentPlayerIndex();
                session.setCurrentPlayerIndex(nextPlayer);
                long nextRemaining = (nextPlayer == newState.whiteSlot)
                        ? newState.whiteRemainingMs
                        : newState.blackRemainingMs;
                session.setTurnDeadline(Instant.ofEpochMilli(clock.millis() + nextRemaining));
                session.setStateJson(engine.serialise(newState));
                session.setVersion(session.getVersion() + 1);
                sessionRepo.save(session);
            }

            GameStateResponse response = buildResponse(session, event);
            broadcast(code, response);
            return response;
        } else {
            throw AppException.badRequest("Online game sync not yet supported for " + session.getGame());
        }
    }

    // ── GET state ────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public GameStateResponse getState(Long userId, String roomCode) {
        String code = roomCode.toUpperCase();
        Room room = roomRepo.findByCode(code)
                .orElseThrow(() -> AppException.notFound("Room not found"));
        boolean isMember = roomPlayerRepo.findByRoomAndUserId(room, userId).isPresent();
        if (!isMember) {
            throw AppException.badRequest("You are not a member of this room");
        }
        GameSession session = sessionRepo.findByRoomCode(code)
                .orElseThrow(() -> AppException.notFound("Game session not found"));
        return buildResponse(session, null);
    }

    // ── Turn timer scheduler ──────────────────────────────────────────────────

    /**
     * Runs every 2 seconds. Auto-rolls/auto-plays for any player whose deadline has passed.
     * After MAX_AUTO_PLAYS consecutive auto-plays, that player forfeits.
     */
    @Scheduled(fixedDelay = 2000)
    public void processExpiredTurns() {
        List<GameSession> expired = sessionRepo.findByStatusAndTurnDeadlineBefore(
                GameSessionStatus.ACTIVE, Instant.now());

        for (GameSession session : expired) {
            ReentrantLock lock = sessionLocks.computeIfAbsent(session.getRoomCode(), k -> new ReentrantLock());
            lock.lock();
            try {
                processExpiredTurn(session);
            } catch (Exception e) {
                log.error("[GAME] Error processing expired turn for room={}: {}", session.getRoomCode(), e.getMessage(), e);
            } finally {
                lock.unlock();
            }
        }
    }

    @Transactional
    protected void processExpiredTurn(GameSession session) {
        // Re-fetch inside transaction
        session = sessionRepo.findById(session.getId()).orElse(null);
        if (session == null || session.getStatus() != GameSessionStatus.ACTIVE) return;
        if (session.getGame() == GameType.CHESS) return; // Chess uses dedicated clock/flag-fall timer
        if (session.getTurnDeadline() == null || Instant.now().isBefore(session.getTurnDeadline())) return;

        String code = session.getRoomCode();
        Room room = roomRepo.findByCode(code).orElse(null);
        if (room == null) return;

        List<RoomPlayer> roomPlayers = roomPlayerRepo.findByRoomOrderBySlotAsc(room);
        int playerIndex = session.getCurrentPlayerIndex();

        if (session.getGame() == GameType.SNAKES) {
            SnakesEngine engine = new SnakesEngine();
            SnakesEngine.SnakesState state = engine.deserialise(session.getStateJson());

            state.consecutiveAutoPlays[playerIndex]++;
            log.info("[GAME] Auto-roll for room={} player={} (auto #{}/{})",
                    code, playerIndex, state.consecutiveAutoPlays[playerIndex], MAX_AUTO_PLAYS);

            if (state.consecutiveAutoPlays[playerIndex] >= MAX_AUTO_PLAYS) {
                handleForfeit(session, room, roomPlayers, playerIndex, state, engine);
                return;
            }

            Map<String, Object> actionMap = Map.of("type", "ROLL");
            ActionResult result = engine.applyAction(engine.serialise(state), playerIndex, actionMap);
            GameEvent event = result.events().get(0);
            SnakesEngine.SnakesState newState = (SnakesEngine.SnakesState) result.newState();
            newState.consecutiveAutoPlays[playerIndex] = state.consecutiveAutoPlays[playerIndex];

            int nextPlayer = computeNextPlayer(newState.forfeited, playerIndex, event.extraTurn(), roomPlayers.size());
            session.setCurrentPlayerIndex(nextPlayer);
            session.setStateJson(engine.serialise(newState));
            session.setVersion(session.getVersion() + 1);
            session.setTurnDeadline(Instant.now().plusSeconds(TURN_TIMEOUT_SECONDS));

            if (event.winner() != null) {
                finishGame(session, event.winner(), roomPlayers);
            } else {
                sessionRepo.save(session);
            }

            GameStateResponse response = buildResponse(session, event);
            broadcast(code, response);

        } else if (session.getGame() == GameType.LUDO) {
            LudoEngine engine = new LudoEngine();
            LudoEngine.LudoState state = engine.deserialise(session.getStateJson());

            state.consecutiveAutoPlays[playerIndex]++;
            log.info("[GAME] Auto-play for room={} player={} (auto #{}/{})",
                    code, playerIndex, state.consecutiveAutoPlays[playerIndex], MAX_AUTO_PLAYS);

            if (state.consecutiveAutoPlays[playerIndex] >= MAX_AUTO_PLAYS) {
                handleLudoForfeit(session, room, roomPlayers, playerIndex, state, engine);
                return;
            }

            GameEvent event;
            LudoEngine.LudoState newState;
            if ("SELECT".equals(state.phase)) {
                int bestTokenId = engine.chooseAutoMoveTokenId(state, playerIndex, state.lastRoll);
                Map<String, Object> actionMap = Map.of("type", "MOVE", "tokenId", bestTokenId);
                ActionResult result = engine.applyAction(engine.serialise(state), playerIndex, actionMap);
                event = result.events().get(0);
                newState = (LudoEngine.LudoState) result.newState();
            } else {
                ActionResult result = engine.autoRollAndPick(state, playerIndex);
                event = result.events().get(0);
                newState = (LudoEngine.LudoState) result.newState();
            }
            newState.consecutiveAutoPlays[playerIndex] = state.consecutiveAutoPlays[playerIndex];

            boolean keepTurn = event.extraTurn() || "SELECT".equals(newState.phase);
            int nextPlayer = computeNextPlayer(newState.forfeited, playerIndex, keepTurn, roomPlayers.size());
            session.setCurrentPlayerIndex(nextPlayer);
            session.setStateJson(engine.serialise(newState));
            session.setVersion(session.getVersion() + 1);
            session.setTurnDeadline(Instant.now().plusSeconds(TURN_TIMEOUT_SECONDS));

            if (event.winner() != null) {
                finishGame(session, event.winner(), roomPlayers);
            } else {
                sessionRepo.save(session);
            }

            GameStateResponse response = buildResponse(session, event);
            broadcast(code, response);
        }
    }

    // ── Chess clock / flag fall scheduler ────────────────────────────────────

    /**
     * Runs every 1 second. Checks active Chess games for flag fall (clock reaching 0).
     */
    @Scheduled(fixedDelay = 1000)
    public void processChessTimeouts() {
        List<GameSession> activeChess = sessionRepo.findByGameAndStatus(GameType.CHESS, GameSessionStatus.ACTIVE);
        for (GameSession session : activeChess) {
            ReentrantLock lock = sessionLocks.computeIfAbsent(session.getRoomCode(), k -> new ReentrantLock());
            lock.lock();
            try {
                checkChessTimeoutForSession(session);
            } catch (Exception e) {
                log.error("[GAME] Error checking chess timeout for room={}: {}", session.getRoomCode(), e.getMessage(), e);
            } finally {
                lock.unlock();
            }
        }
    }

    @Transactional
    public void checkChessTimeoutForSession(GameSession session) {
        session = sessionRepo.findById(session.getId()).orElse(null);
        if (session == null || session.getStatus() != GameSessionStatus.ACTIVE) return;
        if (session.getGame() != GameType.CHESS) return;

        Room room = roomRepo.findByCode(session.getRoomCode()).orElse(null);
        if (room == null) return;
        List<RoomPlayer> roomPlayers = roomPlayerRepo.findByRoomOrderBySlotAsc(room);

        ChessEngine engine = new ChessEngine();
        ChessEngine.ChessState state = engine.deserialise(session.getStateJson());

        long now = clock.millis();
        long elapsed = Math.max(0, now - state.turnStartedAtEpochMs);
        int currentSlot = session.getCurrentPlayerIndex();

        long remaining = (currentSlot == state.whiteSlot)
                ? (state.whiteRemainingMs - elapsed)
                : (state.blackRemainingMs - elapsed);

        if (remaining <= 0) {
            log.info("[GAME] Chess flag fall for room={} playerSlot={}", session.getRoomCode(), currentSlot);
            if (currentSlot == state.whiteSlot) {
                state.whiteRemainingMs = 0;
            } else {
                state.blackRemainingMs = 0;
            }
            int winner = 1 - currentSlot;
            state.winnerIndex = winner;
            state.result = (winner == state.whiteSlot) ? "WHITE_WINS" : "BLACK_WINS";
            state.reason = "TIMEOUT";

            session.setStateJson(engine.serialise(state));
            session.setVersion(session.getVersion() + 1);
            finishGame(session, winner, roomPlayers);

            GameStateResponse response = buildResponse(session, null);
            broadcast(session.getRoomCode(), response);
        }
    }

    // ── Forfeit / Leave ───────────────────────────────────────────────────────

    /**
     * Called by RoomService when a player leaves during an ACTIVE game.
     * With 2 players the other wins. With 3-4 the game continues without the leaver.
     */
    @Transactional
    public void handlePlayerLeave(String roomCode, Long userId) {
        String code = roomCode.toUpperCase();
        GameSession session = sessionRepo.findByRoomCode(code).orElse(null);
        if (session == null || session.getStatus() != GameSessionStatus.ACTIVE) return;

        Room room = roomRepo.findByCode(code).orElse(null);
        if (room == null) return;

        List<RoomPlayer> roomPlayers = roomPlayerRepo.findByRoomOrderBySlotAsc(room);
        int playerIndex = findPlayerIndex(roomPlayers, userId);
        if (playerIndex == -1) return;

        ReentrantLock lock = sessionLocks.computeIfAbsent(code, k -> new ReentrantLock());
        lock.lock();
        try {
            if (session.getGame() == GameType.SNAKES) {
                SnakesEngine engine = new SnakesEngine();
                SnakesEngine.SnakesState state = engine.deserialise(session.getStateJson());
                handleForfeit(session, room, roomPlayers, playerIndex, state, engine);
            } else if (session.getGame() == GameType.LUDO) {
                LudoEngine engine = new LudoEngine();
                LudoEngine.LudoState state = engine.deserialise(session.getStateJson());
                handleLudoForfeit(session, room, roomPlayers, playerIndex, state, engine);
            } else if (session.getGame() == GameType.CHESS) {
                ChessEngine engine = new ChessEngine();
                ChessEngine.ChessState state = engine.deserialise(session.getStateJson());
                handleChessForfeit(session, room, roomPlayers, playerIndex, state, engine);
            }
        } finally {
            lock.unlock();
        }
    }

    // ── Internal forfeit helpers ─────────────────────────────────────────────

    private void handleForfeit(GameSession session, Room room,
                                List<RoomPlayer> roomPlayers, int playerIndex,
                                SnakesEngine.SnakesState state, SnakesEngine engine) {
        state.forfeited[playerIndex] = true;
        log.info("[GAME] Snakes player forfeited room={} playerIndex={}", session.getRoomCode(), playerIndex);

        long active = 0;
        int lastActive = -1;
        for (int i = 0; i < state.numberOfPlayers; i++) {
            if (!state.forfeited[i]) {
                active++;
                lastActive = i;
            }
        }

        if (active <= 1) {
            int winner = lastActive >= 0 ? lastActive : (playerIndex == 0 ? 1 : 0);
            state.winnerIndex = winner;
            GameEvent event = new GameEvent(playerIndex, 0, 0, 0, null, false, winner);
            session.setStateJson(engine.serialise(state));
            finishGame(session, winner, roomPlayers);
            GameStateResponse response = buildResponse(session, event);
            broadcast(session.getRoomCode(), response);
        } else {
            int nextPlayer = computeNextPlayer(state.forfeited, playerIndex, false, state.numberOfPlayers);
            session.setCurrentPlayerIndex(nextPlayer);
            session.setStateJson(engine.serialise(state));
            session.setVersion(session.getVersion() + 1);
            session.setTurnDeadline(Instant.now().plusSeconds(TURN_TIMEOUT_SECONDS));
            sessionRepo.save(session);
            GameStateResponse response = buildResponse(session, null);
            broadcast(session.getRoomCode(), response);
        }
    }

    private void handleChessForfeit(GameSession session, Room room,
                                    List<RoomPlayer> roomPlayers, int playerIndex,
                                    ChessEngine.ChessState state, ChessEngine engine) {
        state.forfeited[playerIndex] = true;
        log.info("[GAME] Chess player forfeited room={} playerIndex={}", session.getRoomCode(), playerIndex);

        int winner = 1 - playerIndex;
        state.winnerIndex = winner;
        state.result = (winner == state.whiteSlot) ? "WHITE_WINS" : "BLACK_WINS";
        state.reason = "FORFEIT";
        GameEvent event = new GameEvent(playerIndex, 0, 0, 0, "FORFEIT", false, winner);
        session.setStateJson(engine.serialise(state));
        session.setVersion(session.getVersion() + 1);
        finishGame(session, winner, roomPlayers);
        GameStateResponse response = buildResponse(session, event);
        broadcast(session.getRoomCode(), response);
    }

    private void handleLudoForfeit(GameSession session, Room room,
                                   List<RoomPlayer> roomPlayers, int playerIndex,
                                   LudoEngine.LudoState state, LudoEngine engine) {
        state.forfeited[playerIndex] = true;
        Arrays.fill(state.tokens[playerIndex], -1);
        log.info("[GAME] Ludo player forfeited room={} playerIndex={}", session.getRoomCode(), playerIndex);

        long active = 0;
        int lastActive = -1;
        for (int i = 0; i < state.numberOfPlayers; i++) {
            if (!state.forfeited[i]) {
                active++;
                lastActive = i;
            }
        }

        if (active <= 1) {
            int winner = lastActive >= 0 ? lastActive : (playerIndex == 0 ? 1 : 0);
            state.winnerIndex = winner;
            GameEvent event = new GameEvent(playerIndex, 0, 0, 0, "FORFEIT", false, winner);
            session.setStateJson(engine.serialise(state));
            finishGame(session, winner, roomPlayers);
            GameStateResponse response = buildResponse(session, event);
            broadcast(session.getRoomCode(), response);
        } else {
            state.phase = "ROLL";
            state.movableTokenIds = Collections.emptyList();
            state.consecutiveSixes = 0;

            int nextPlayer = session.getCurrentPlayerIndex();
            if (nextPlayer == playerIndex || state.forfeited[nextPlayer]) {
                nextPlayer = computeNextPlayer(state.forfeited, playerIndex, false, state.numberOfPlayers);
            }
            session.setCurrentPlayerIndex(nextPlayer);
            session.setStateJson(engine.serialise(state));
            session.setVersion(session.getVersion() + 1);
            session.setTurnDeadline(Instant.now().plusSeconds(TURN_TIMEOUT_SECONDS));
            sessionRepo.save(session);
            GameStateResponse response = buildResponse(session, null);
            broadcast(session.getRoomCode(), response);
        }
    }

    /** Finds the next non-forfeited player in turn order. */
    private int computeNextPlayer(boolean[] forfeited, int currentIndex,
                                  boolean keepTurn, int totalPlayers) {
        if (keepTurn && !forfeited[currentIndex]) return currentIndex;
        for (int i = 1; i <= totalPlayers; i++) {
            int next = (currentIndex + i) % totalPlayers;
            if (!forfeited[next]) return next;
        }
        return currentIndex;
    }

    private GameSession requireActiveSession(String code) {
        GameSession session = sessionRepo.findByRoomCode(code)
                .orElseThrow(() -> AppException.notFound("Game session not found for room " + code));
        if (session.getStatus() != GameSessionStatus.ACTIVE) {
            throw AppException.badRequest("Game is not active");
        }
        return session;
    }

    private int findPlayerIndex(List<RoomPlayer> roomPlayers, Long userId) {
        for (int i = 0; i < roomPlayers.size(); i++) {
            if (roomPlayers.get(i).getUser().getId().equals(userId)) return i;
        }
        return -1;
    }

    // ── Finish & rewards ──────────────────────────────────────────────────────

    /**
     * Marks the session FINISHED, awards points/coins via a new Match (mode=ONLINE),
     * and closes the room. Idempotent: if session already FINISHED, skips reward recording.
     */
    private void finishGame(GameSession session, int winnerIndex, List<RoomPlayer> roomPlayers) {
        if (session.getStatus() == GameSessionStatus.FINISHED) return;

        session.setStatus(GameSessionStatus.FINISHED);
        sessionRepo.save(session);

        Match match = matchRepo.save(Match.builder()
                .game(session.getGame())
                .mode(MatchMode.ONLINE)
                .build());

        int[] winRewards = WIN_REWARDS.getOrDefault(session.getGame(), new int[]{50, 20});

        for (int i = 0; i < roomPlayers.size(); i++) {
            User user = roomPlayers.get(i).getUser();
            boolean won = (i == winnerIndex);
            int pts   = won ? winRewards[0] : 10;
            int coins = won ? winRewards[1] : 0;

            String opponentLabel = roomPlayers.stream()
                    .filter(rp -> !rp.getUser().getId().equals(user.getId()))
                    .map(rp -> rp.getUser().getName() != null ? rp.getUser().getName() : "Player")
                    .reduce((a, b) -> a + ", " + b)
                    .orElse("Opponent");

            matchPlayerRepo.save(MatchPlayer.builder()
                    .match(match)
                    .user(user)
                    .result(won ? MatchResult.WON : MatchResult.LOST)
                    .pointsEarned(pts)
                    .coinsEarned(coins)
                    .opponentLabel(opponentLabel)
                    .scoreText(null)
                    .build());

            user.setPoints(user.getPoints() + pts);
            user.setCoins(user.getCoins() + coins);
            userRepo.save(user);
        }

        Room room = roomRepo.findByCode(session.getRoomCode()).orElse(null);
        if (room != null) {
            room.setStatus(RoomStatus.CLOSED);
            roomRepo.save(room);
        }

        log.info("[GAME] Session finished room={} winner=player#{} matchId={}",
                session.getRoomCode(), winnerIndex, match.getId());
    }

    private void finishGameDraw(GameSession session, List<RoomPlayer> roomPlayers) {
        if (session.getStatus() == GameSessionStatus.FINISHED) return;

        session.setStatus(GameSessionStatus.FINISHED);
        sessionRepo.save(session);

        Match match = matchRepo.save(Match.builder()
                .game(session.getGame())
                .mode(MatchMode.ONLINE)
                .build());

        for (int i = 0; i < roomPlayers.size(); i++) {
            User user = roomPlayers.get(i).getUser();
            int pts = 30;
            int coins = 10;

            String opponentLabel = roomPlayers.stream()
                    .filter(rp -> !rp.getUser().getId().equals(user.getId()))
                    .map(rp -> rp.getUser().getName() != null ? rp.getUser().getName() : "Player")
                    .reduce((a, b) -> a + ", " + b)
                    .orElse("Opponent");

            matchPlayerRepo.save(MatchPlayer.builder()
                    .match(match)
                    .user(user)
                    .result(MatchResult.DRAW)
                    .pointsEarned(pts)
                    .coinsEarned(coins)
                    .opponentLabel(opponentLabel)
                    .scoreText("Draw")
                    .build());

            user.setPoints(user.getPoints() + pts);
            user.setCoins(user.getCoins() + coins);
            userRepo.save(user);
        }

        Room room = roomRepo.findByCode(session.getRoomCode()).orElse(null);
        if (room != null) {
            room.setStatus(RoomStatus.CLOSED);
            roomRepo.save(room);
        }

        log.info("[GAME] Session finished DRAW room={} matchId={}",
                session.getRoomCode(), match.getId());
    }

    // ── STOMP broadcast ───────────────────────────────────────────────────────

    private void broadcast(String roomCode, GameStateResponse payload) {
        try {
            ws.convertAndSend("/topic/games/" + roomCode, payload);
        } catch (Exception e) {
            log.debug("[GAME] STOMP broadcast failed for room={}: {}", roomCode, e.getMessage());
        }
    }

    // ── Response builder ──────────────────────────────────────────────────────

    private GameStateResponse buildResponse(GameSession session, GameEvent lastEvent) {
        Room room = roomRepo.findByCode(session.getRoomCode()).orElse(null);
        List<RoomPlayer> roomPlayers = room != null
                ? roomPlayerRepo.findByRoomOrderBySlotAsc(room)
                : List.of();

        List<GameStateResponse.PlayerState> playerStates = new ArrayList<>();
        Integer winnerIndex = null;
        GameStateResponse.LudoStateResponse ludoStateResponse = null;
        GameStateResponse.ChessStateResponse chessStateResponse = null;

        if (session.getGame() == GameType.SNAKES) {
            SnakesEngine engine = new SnakesEngine();
            SnakesEngine.SnakesState state = engine.deserialise(session.getStateJson());
            for (int i = 0; i < roomPlayers.size(); i++) {
                RoomPlayer rp = roomPlayers.get(i);
                int pos = (i < state.positions.length) ? state.positions[i] : 0;
                boolean forfeited = (i < state.forfeited.length) && state.forfeited[i];
                playerStates.add(new GameStateResponse.PlayerState(
                        rp.getSlot(),
                        rp.getUser().getId(),
                        rp.getUser().getName(),
                        rp.getUser().getAvatarId(),
                        pos,
                        forfeited
                ));
            }
            winnerIndex = state.winnerIndex >= 0 ? state.winnerIndex : null;

        } else if (session.getGame() == GameType.LUDO) {
            LudoEngine engine = new LudoEngine();
            LudoEngine.LudoState state = engine.deserialise(session.getStateJson());
            List<List<Integer>> tokenProgress = new ArrayList<>();
            for (int i = 0; i < roomPlayers.size(); i++) {
                RoomPlayer rp = roomPlayers.get(i);
                boolean forfeited = (i < state.forfeited.length) && state.forfeited[i];
                int maxProgress = 0;
                List<Integer> playerTokens = new ArrayList<>();
                if (i < state.tokens.length) {
                    for (int t = 0; t < 4; t++) {
                        int prog = state.tokens[i][t];
                        playerTokens.add(prog);
                        if (prog > maxProgress) maxProgress = prog;
                    }
                } else {
                    for (int t = 0; t < 4; t++) playerTokens.add(0);
                }
                tokenProgress.add(playerTokens);
                playerStates.add(new GameStateResponse.PlayerState(
                        rp.getSlot(),
                        rp.getUser().getId(),
                        rp.getUser().getName(),
                        rp.getUser().getAvatarId(),
                        maxProgress,
                        forfeited
                ));
            }
            winnerIndex = state.winnerIndex >= 0 ? state.winnerIndex : null;
            ludoStateResponse = new GameStateResponse.LudoStateResponse(
                    state.phase,
                    tokenProgress,
                    state.movableTokenIds != null ? state.movableTokenIds : List.of(),
                    state.consecutiveSixes
            );
        } else if (session.getGame() == GameType.CHESS) {
            ChessEngine engine = new ChessEngine();
            ChessEngine.ChessState state = engine.deserialise(session.getStateJson());
            for (int i = 0; i < roomPlayers.size(); i++) {
                RoomPlayer rp = roomPlayers.get(i);
                boolean forfeited = (i < state.forfeited.length) && state.forfeited[i];
                playerStates.add(new GameStateResponse.PlayerState(
                        rp.getSlot(),
                        rp.getUser().getId(),
                        rp.getUser().getName(),
                        rp.getUser().getAvatarId(),
                        0,
                        forfeited
                ));
            }
            winnerIndex = state.winnerIndex >= 0 ? state.winnerIndex : null;

            long now = clock.millis();
            long currentWhiteTime = state.whiteRemainingMs;
            long currentBlackTime = state.blackRemainingMs;
            if (session.getStatus() == GameSessionStatus.ACTIVE) {
                long elapsed = Math.max(0, now - state.turnStartedAtEpochMs);
                if (session.getCurrentPlayerIndex() == state.whiteSlot) {
                    currentWhiteTime = Math.max(0, state.whiteRemainingMs - elapsed);
                } else {
                    currentBlackTime = Math.max(0, state.blackRemainingMs - elapsed);
                }
            }

            chessStateResponse = new GameStateResponse.ChessStateResponse(
                    state.fen,
                    state.moves != null ? state.moves : List.of(),
                    state.lastMove,
                    state.inCheck,
                    state.whiteSlot,
                    currentWhiteTime,
                    currentBlackTime,
                    now,
                    state.pendingDrawOfferSlot,
                    state.result,
                    state.reason
            );
        }

        GameStateResponse.LastEvent lastEventDto = null;
        Integer lastRoll = null;
        if (lastEvent != null) {
            lastRoll = lastEvent.roll();
            lastEventDto = new GameStateResponse.LastEvent(
                    lastEvent.playerIndex(),
                    lastEvent.roll(),
                    lastEvent.from(),
                    lastEvent.to(),
                    lastEvent.via(),
                    lastEvent.extraTurn(),
                    lastEvent.winner()
            );
        }

        return new GameStateResponse(
                session.getRoomCode(),
                session.getGame().name(),
                session.getStatus().name(),
                session.getVersion(),
                playerStates,
                session.getCurrentPlayerIndex(),
                lastRoll,
                lastEventDto,
                session.getTurnDeadline(),
                winnerIndex,
                ludoStateResponse,
                chessStateResponse
        );
    }

    // ── Engine factory ────────────────────────────────────────────────────────

    private GameEngine engineFor(GameType game) {
        return switch (game) {
            case SNAKES -> new SnakesEngine();
            case LUDO -> new LudoEngine();
            case CHESS -> new ChessEngine();
            default -> throw AppException.badRequest(
                    "Online game sync not yet supported for " + game);
        };
    }
}
