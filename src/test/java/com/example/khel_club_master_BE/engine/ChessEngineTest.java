package com.example.khel_club_master_BE.engine;

import com.example.khel_club_master_BE.dto.GameActionRequest;
import com.example.khel_club_master_BE.dto.GameStateResponse;
import com.example.khel_club_master_BE.dto.StatsResponse;
import com.example.khel_club_master_BE.entity.*;
import com.example.khel_club_master_BE.repository.*;
import com.example.khel_club_master_BE.service.GameSessionService;
import com.example.khel_club_master_BE.service.MatchService;
import com.example.khel_club_master_BE.service.RoomService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("dev")
public class ChessEngineTest {

    private ChessEngine engine;
    private List<GameEngine.SessionPlayer> twoPlayers;

    @Autowired
    private GameSessionService gameSessionService;

    @Autowired
    private RoomService roomService;

    @Autowired
    private MatchService matchService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private RoomPlayerRepository roomPlayerRepository;

    @Autowired
    private GameSessionRepository gameSessionRepository;

    @Autowired
    private MatchRepository matchRepository;

    @Autowired
    private MatchPlayerRepository matchPlayerRepository;

    @BeforeEach
    void setUp() {
        engine = new ChessEngine();
        twoPlayers = List.of(
                new GameEngine.SessionPlayer(0, 101L, "Alice", null),
                new GameEngine.SessionPlayer(1, 102L, "Bob", null)
        );
    }

    private ChessEngine.ChessState stateWithWhiteSlot(int whiteSlot) {
        ChessEngine.ChessState state = (ChessEngine.ChessState) engine.initialState(twoPlayers);
        state.whiteSlot = whiteSlot;
        return state;
    }

    // ── 1. Legal move applied, FEN and SAN move list updated ─────────────────
    @Test
    @DisplayName("1. Legal move applied, FEN and SAN move list updated")
    void test1_legalMoveApplied() {
        ChessEngine.ChessState state = stateWithWhiteSlot(0);
        String json = engine.serialise(state);

        GameEngine.ActionResult result = engine.applyAction(json, 0, Map.of(
                "type", "MOVE",
                "from", "e2",
                "to", "e4"
        ));

        ChessEngine.ChessState newState = (ChessEngine.ChessState) result.newState();
        assertThat(newState.moves).containsExactly("e4");
        assertThat(newState.uciMoves).containsExactly("e2e4");
        assertThat(newState.lastMove).isNotNull();
        assertThat(newState.lastMove.from()).isEqualTo("e2");
        assertThat(newState.lastMove.to()).isEqualTo("e4");
        assertThat(newState.lastMove.san()).isEqualTo("e4");
        assertThat(newState.lastMove.capture()).isFalse();
        assertThat(newState.fen).contains("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR");
        assertThat(newState.inCheck).isFalse();
    }

    // ── 2. Illegal move rejected with 400 'Illegal move' & never changes state ──
    @Test
    @DisplayName("2. Illegal move rejected with 400 'Illegal move' and never changes state")
    void test2_illegalMoveRejected() {
        ChessEngine.ChessState state = stateWithWhiteSlot(0);
        state.pendingDrawOfferSlot = 1;
        String jsonBefore = engine.serialise(state);

        assertThatThrownBy(() -> engine.applyAction(jsonBefore, 0, Map.of(
                "type", "MOVE",
                "from", "e2",
                "to", "e5" // Pawn cannot jump 3 squares
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Illegal move");

        // Invalid square string
        assertThatThrownBy(() -> engine.applyAction(jsonBefore, 0, Map.of(
                "type", "MOVE",
                "from", "z9",
                "to", "e4"
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Illegal move");

        // Verify state is completely unchanged
        ChessEngine.ChessState stateAfter = engine.deserialise(jsonBefore);
        assertThat(stateAfter.pendingDrawOfferSlot).isEqualTo(1);
        assertThat(stateAfter.moves).isEmpty();
        assertThat(stateAfter.uciMoves).isEmpty();
        assertThat(stateAfter.fen).isEqualTo(state.fen);
    }

    // ── 3. Move out of turn rejected with 400 'Not your turn' ────────────────
    @Test
    @DisplayName("3. Move out of turn rejected with 400 'Not your turn'")
    void test3_moveOutOfTurnRejected() {
        ChessEngine.ChessState state = stateWithWhiteSlot(0); // White is slot 0
        String json = engine.serialise(state);

        // Player 1 (Black) tries to move on White's turn
        assertThatThrownBy(() -> engine.applyAction(json, 1, Map.of(
                "type", "MOVE",
                "from", "e7",
                "to", "e5"
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Not your turn");
    }

    // ── 4. Promotion to Queen succeeds; promotion without piece rejected ─────
    @Test
    @DisplayName("4. Promotion to Queen succeeds; promotion without piece rejected")
    void test4_promotionRules() {
        // White pawn on a7, king on e8, white to move
        ChessEngine.ChessState state = stateWithWhiteSlot(0);
        state.fen = "4k3/P7/8/8/8/8/8/4K3 w - - 0 1";
        state.uciMoves.clear();
        String json = engine.serialise(state);

        // Missing promotion piece -> rejected
        assertThatThrownBy(() -> engine.applyAction(json, 0, Map.of(
                "type", "MOVE",
                "from", "a7",
                "to", "a8"
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Promotion piece required");

        // Promotion with 'Q' -> succeeds
        GameEngine.ActionResult result = engine.applyAction(json, 0, Map.of(
                "type", "MOVE",
                "from", "a7",
                "to", "a8",
                "promotion", "Q"
        ));

        ChessEngine.ChessState newState = (ChessEngine.ChessState) result.newState();
        assertThat(newState.lastMove.promotion()).isEqualTo("Q");
        assertThat(newState.fen).contains("Q");
    }

    // ── 5. Checkmate detected (e.g. Scholar's mate), winner awarded ──────────
    @Test
    @DisplayName("5. Checkmate detected (Scholar's mate), winner awarded")
    void test5_scholarsMateCheckmate() {
        ChessEngine.ChessState state = stateWithWhiteSlot(0);

        // 1. e4 e5
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "e2", "to", "e4")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "e7", "to", "e5")).newState();

        // 2. Bc4 Nc6
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "f1", "to", "c4")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "b8", "to", "c6")).newState();

        // 3. Qh5 Nf6
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "d1", "to", "h5")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "g8", "to", "f6")).newState();

        // 4. Qxf7# (Checkmate!)
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "h5", "to", "f7")).newState();

        assertThat(state.winnerIndex).isEqualTo(0);
        assertThat(state.result).isEqualTo("WHITE_WINS");
        assertThat(state.reason).isEqualTo("CHECKMATE");
    }

    // ── 6. Stalemate detected, result DRAW, reason STALEMATE ──────────────────
    @Test
    @DisplayName("6. Stalemate detected, result DRAW, reason STALEMATE")
    void test6_stalemateDetected() {
        // Setup position where White moves Queen to b6 to stalemate Black King on a8
        ChessEngine.ChessState state = stateWithWhiteSlot(0);
        state.fen = "k7/2K5/8/1Q6/8/8/8/8 w - - 0 1";
        state.uciMoves.clear();

        GameEngine.ActionResult result = engine.applyAction(engine.serialise(state), 0, Map.of(
                "type", "MOVE",
                "from", "b5",
                "to", "b6"
        ));

        ChessEngine.ChessState newState = (ChessEngine.ChessState) result.newState();
        assertThat(newState.isDraw).isTrue();
        assertThat(newState.winnerIndex).isEqualTo(-1);
        assertThat(newState.result).isEqualTo("DRAW");
        assertThat(newState.reason).isEqualTo("STALEMATE");
    }

    // ── 7. Insufficient material detected, result DRAW, reason INSUFFICIENT_MATERIAL
    @Test
    @DisplayName("7. Insufficient material detected, result DRAW, reason INSUFFICIENT_MATERIAL")
    void test7_insufficientMaterialDetected() {
        // King + Bishop vs King
        ChessEngine.ChessState state = stateWithWhiteSlot(0);
        state.fen = "4k3/8/8/8/8/8/8/2B1K3 w - - 0 1";
        state.uciMoves.clear();

        GameEngine.ActionResult result = engine.applyAction(engine.serialise(state), 0, Map.of(
                "type", "MOVE",
                "from", "c1",
                "to", "d2"
        ));

        ChessEngine.ChessState newState = (ChessEngine.ChessState) result.newState();
        assertThat(newState.isDraw).isTrue();
        assertThat(newState.winnerIndex).isEqualTo(-1);
        assertThat(newState.result).isEqualTo("DRAW");
        assertThat(newState.reason).isEqualTo("INSUFFICIENT_MATERIAL");
    }

    // ── 8. Threefold repetition detected, result DRAW, reason REPETITION ─────
    @Test
    @DisplayName("8. Threefold repetition detected, result DRAW, reason REPETITION")
    void test8_threefoldRepetition() {
        ChessEngine.ChessState state = stateWithWhiteSlot(0);

        // Repetition cycle 1
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "g1", "to", "f3")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "g8", "to", "f6")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "f3", "to", "g1")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "f6", "to", "g8")).newState();

        // Repetition cycle 2
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "g1", "to", "f3")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "g8", "to", "f6")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "f3", "to", "g1")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "f6", "to", "g8")).newState();

        assertThat(state.isDraw).isTrue();
        assertThat(state.winnerIndex).isEqualTo(-1);
        assertThat(state.result).isEqualTo("DRAW");
        assertThat(state.reason).isEqualTo("REPETITION");
    }

    @Test
    @DisplayName("8b. Fifty-move rule ends game with DRAW and FIFTY_MOVE")
    void test8b_fiftyMoveRule() {
        ChessEngine.ChessState state = stateWithWhiteSlot(0);
        // Halfmove counter at 99; moving rook without pawn move or capture reaches 100
        state.fen = "4k3/8/8/8/8/8/8/4K2R w - - 99 50";
        state.uciMoves.clear();

        GameEngine.ActionResult result = engine.applyAction(engine.serialise(state), 0, Map.of(
                "type", "MOVE",
                "from", "h1",
                "to", "h2"
        ));

        ChessEngine.ChessState newState = (ChessEngine.ChessState) result.newState();
        assertThat(newState.isDraw).isTrue();
        assertThat(newState.winnerIndex).isEqualTo(-1);
        assertThat(newState.result).isEqualTo("DRAW");
        assertThat(newState.reason).isEqualTo("FIFTY_MOVE");
    }

    @Test
    @DisplayName("Clock: only the side to move loses clock time")
    void test_onlySideToMoveLosesClockTime() {
        ChessEngine.ChessState state = stateWithWhiteSlot(0);
        long start = 1_000_000L;
        state.turnStartedAtEpochMs = start;
        state.whiteRemainingMs = 600_000L;
        state.blackRemainingMs = 600_000L;

        // White moves after 5000 ms
        GameEngine.ActionResult result = engine.applyAction(engine.serialise(state), 0, Map.of(
                "type", "MOVE",
                "from", "e2",
                "to", "e4",
                "currentTimeMs", start + 5000L
        ));

        ChessEngine.ChessState newState = (ChessEngine.ChessState) result.newState();
        // White lost exactly 5000ms
        assertThat(newState.whiteRemainingMs).isEqualTo(595_000L);
        // Black lost 0ms
        assertThat(newState.blackRemainingMs).isEqualTo(600_000L);
    }

    // ── 9. Castling (kingside and queenside) and en passant work ─────────────
    @Test
    @DisplayName("9. Castling and en passant work")
    void test9_castlingAndEnPassant() {
        // Kingside castling
        ChessEngine.ChessState state = stateWithWhiteSlot(0);
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "e2", "to", "e4")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "e7", "to", "e5")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "g1", "to", "f3")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "b8", "to", "c6")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "f1", "to", "c4")).newState();
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 1, Map.of("type", "MOVE", "from", "f8", "to", "c5")).newState();

        // e1 -> g1 (castling)
        state = (ChessEngine.ChessState) engine.applyAction(engine.serialise(state), 0, Map.of("type", "MOVE", "from", "e1", "to", "g1")).newState();
        assertThat(state.lastMove.san()).isEqualTo("O-O");
        assertThat(state.fen).contains("RNBQ1RK1"); // King on g1, rook on f1

        // En passant test
        ChessEngine.ChessState epState = stateWithWhiteSlot(0);
        epState = (ChessEngine.ChessState) engine.applyAction(engine.serialise(epState), 0, Map.of("type", "MOVE", "from", "e2", "to", "e4")).newState();
        epState = (ChessEngine.ChessState) engine.applyAction(engine.serialise(epState), 1, Map.of("type", "MOVE", "from", "g8", "to", "f6")).newState();
        epState = (ChessEngine.ChessState) engine.applyAction(engine.serialise(epState), 0, Map.of("type", "MOVE", "from", "e4", "to", "e5")).newState();
        epState = (ChessEngine.ChessState) engine.applyAction(engine.serialise(epState), 1, Map.of("type", "MOVE", "from", "d7", "to", "d5")).newState();

        // En passant capture e5 -> d6
        epState = (ChessEngine.ChessState) engine.applyAction(engine.serialise(epState), 0, Map.of("type", "MOVE", "from", "e5", "to", "d6")).newState();
        assertThat(epState.lastMove.capture()).isTrue();
        assertThat(epState.lastMove.san()).isEqualTo("exd6");
    }

    // ── 10. Resign finishes game with opponent win, reason RESIGNATION ────────
    @Test
    @DisplayName("10. Resign finishes game with opponent win, reason RESIGNATION")
    void test10_resign() {
        ChessEngine.ChessState state = stateWithWhiteSlot(0);

        GameEngine.ActionResult result = engine.applyAction(engine.serialise(state), 0, Map.of("type", "RESIGN"));
        ChessEngine.ChessState newState = (ChessEngine.ChessState) result.newState();

        assertThat(newState.winnerIndex).isEqualTo(1);
        assertThat(newState.result).isEqualTo("BLACK_WINS");
        assertThat(newState.reason).isEqualTo("RESIGNATION");
    }

    // ── 11. Draw offer accepted, declined, auto-declined on move ─────────────
    @Test
    @DisplayName("11. Draw offer accepted, declined, auto-declined on move")
    void test11_drawOffers() {
        // Acceptance
        ChessEngine.ChessState s1 = stateWithWhiteSlot(0);
        s1 = (ChessEngine.ChessState) engine.applyAction(engine.serialise(s1), 0, Map.of("type", "OFFER_DRAW")).newState();
        assertThat(s1.pendingDrawOfferSlot).isEqualTo(0);

        s1 = (ChessEngine.ChessState) engine.applyAction(engine.serialise(s1), 1, Map.of("type", "ACCEPT_DRAW")).newState();
        assertThat(s1.isDraw).isTrue();
        assertThat(s1.winnerIndex).isEqualTo(-1);
        assertThat(s1.result).isEqualTo("DRAW");
        assertThat(s1.reason).isEqualTo("AGREEMENT");

        // Decline
        ChessEngine.ChessState s2 = stateWithWhiteSlot(0);
        s2 = (ChessEngine.ChessState) engine.applyAction(engine.serialise(s2), 0, Map.of("type", "OFFER_DRAW")).newState();
        s2 = (ChessEngine.ChessState) engine.applyAction(engine.serialise(s2), 1, Map.of("type", "DECLINE_DRAW")).newState();
        assertThat(s2.pendingDrawOfferSlot).isNull();
        assertThat(s2.result).isNull();

        // Auto-decline on move
        ChessEngine.ChessState s3 = stateWithWhiteSlot(0);
        s3 = (ChessEngine.ChessState) engine.applyAction(engine.serialise(s3), 0, Map.of("type", "MOVE", "from", "e2", "to", "e4")).newState();
        s3 = (ChessEngine.ChessState) engine.applyAction(engine.serialise(s3), 0, Map.of("type", "OFFER_DRAW")).newState();
        assertThat(s3.pendingDrawOfferSlot).isEqualTo(0);

        // Player 1 plays move -> auto-declines offer
        s3 = (ChessEngine.ChessState) engine.applyAction(engine.serialise(s3), 1, Map.of("type", "MOVE", "from", "e7", "to", "e5")).newState();
        assertThat(s3.pendingDrawOfferSlot).isNull();

        // Max 3 offers
        ChessEngine.ChessState s4 = stateWithWhiteSlot(0);
        for (int i = 0; i < 3; i++) {
            s4 = (ChessEngine.ChessState) engine.applyAction(engine.serialise(s4), 0, Map.of("type", "OFFER_DRAW")).newState();
            s4 = (ChessEngine.ChessState) engine.applyAction(engine.serialise(s4), 1, Map.of("type", "DECLINE_DRAW")).newState();
        }
        final ChessEngine.ChessState finalS4 = s4;
        assertThatThrownBy(() -> engine.applyAction(engine.serialise(finalS4), 0, Map.of("type", "OFFER_DRAW")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Maximum draw offers reached");
    }

    // ── 12. Flag fall: scheduled timeout marks opponent winner with TIMEOUT ──
    @Test
    @DisplayName("12. Flag fall timeout marks opponent winner with TIMEOUT")
    @Transactional
    void test12_flagFallTimeout() {
        User u1 = userRepository.save(User.builder().phone("9999000101").name("U1").build());
        User u2 = userRepository.save(User.builder().phone("9999000102").name("U2").build());

        var createRes = roomService.createRoom(u1.getId(), GameType.CHESS, 2);
        String code = createRes.code();
        roomService.joinRoom(u2.getId(), code);
        roomService.setReady(u2.getId(), code, true);
        roomService.startGame(u1.getId(), code);

        GameSession session = gameSessionRepository.findByRoomCode(code).orElseThrow();
        int currentSlot = session.getCurrentPlayerIndex();
        int expectedWinner = 1 - currentSlot;

        // Advance clock by 11 minutes (past 10 min flag fall)
        Instant future = Instant.now().plus(Duration.ofMinutes(11));
        gameSessionService.setClock(Clock.fixed(future, ZoneOffset.UTC));

        try {
            gameSessionService.checkChessTimeoutForSession(session);

            GameSession updated = gameSessionRepository.findByRoomCode(code).orElseThrow();
            assertThat(updated.getStatus()).isEqualTo(GameSessionStatus.FINISHED);

            ChessEngine.ChessState state = engine.deserialise(updated.getStateJson());
            assertThat(state.winnerIndex).isEqualTo(expectedWinner);
            assertThat(state.reason).isEqualTo("TIMEOUT");
        } finally {
            gameSessionService.setClock(Clock.systemUTC());
        }
    }

    // ── 13. Forfeit on leave finishes with opponent win, reason FORFEIT ──────
    @Test
    @DisplayName("13. Forfeit on leave finishes with opponent win, reason FORFEIT")
    @Transactional
    void test13_forfeitOnLeave() {
        User u1 = userRepository.save(User.builder().phone("9999000201").name("U1").build());
        User u2 = userRepository.save(User.builder().phone("9999000202").name("U2").build());

        var createRes = roomService.createRoom(u1.getId(), GameType.CHESS, 2);
        String code = createRes.code();
        roomService.joinRoom(u2.getId(), code);
        roomService.setReady(u2.getId(), code, true);
        roomService.startGame(u1.getId(), code);

        // Player u1 leaves during active game -> u2 wins
        gameSessionService.handlePlayerLeave(code, u1.getId());

        GameSession updated = gameSessionRepository.findByRoomCode(code).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(GameSessionStatus.FINISHED);

        ChessEngine.ChessState state = engine.deserialise(updated.getStateJson());
        assertThat(state.winnerIndex).isEqualTo(1); // u2 is slot 1
        assertThat(state.reason).isEqualTo("FORFEIT");
    }

    // ── 14. DRAW recorded once in MatchHistory, stats gamesPlayed+1, gamesWon unchanged
    @Test
    @DisplayName("14. DRAW recorded once in MatchHistory, stats reflect gamesPlayed+1, gamesWon unchanged")
    @Transactional
    void test14_drawRecordedInMatchHistoryAndStats() {
        User u1 = userRepository.save(User.builder().phone("9999000301").name("U1").points(100).coins(50).build());
        User u2 = userRepository.save(User.builder().phone("9999000302").name("U2").points(100).coins(50).build());

        var createRes = roomService.createRoom(u1.getId(), GameType.CHESS, 2);
        String code = createRes.code();
        roomService.joinRoom(u2.getId(), code);
        roomService.setReady(u2.getId(), code, true);
        roomService.startGame(u1.getId(), code);

        GameSession session = gameSessionRepository.findByRoomCode(code).orElseThrow();

        // Player 0 offers draw
        GameStateResponse r1 = gameSessionService.handleAction(u1.getId(), code,
                new GameActionRequest("OFFER_DRAW", session.getVersion()));

        // Player 1 accepts draw
        GameStateResponse r2 = gameSessionService.handleAction(u2.getId(), code,
                new GameActionRequest("ACCEPT_DRAW", r1.version()));

        assertThat(r2.status()).isEqualTo("FINISHED");
        assertThat(r2.chessState().result()).isEqualTo("DRAW");
        assertThat(r2.chessState().reason()).isEqualTo("AGREEMENT");

        // Verify rewards: draw awards 30 points and 10 coins
        User refreshedU1 = userRepository.findById(u1.getId()).orElseThrow();
        User refreshedU2 = userRepository.findById(u2.getId()).orElseThrow();
        assertThat(refreshedU1.getPoints()).isEqualTo(130);
        assertThat(refreshedU1.getCoins()).isEqualTo(60);
        assertThat(refreshedU2.getPoints()).isEqualTo(130);
        assertThat(refreshedU2.getCoins()).isEqualTo(60);

        // Verify stats
        StatsResponse stats1 = matchService.getStats(u1.getId());
        assertThat(stats1.played()).isEqualTo(1);
        assertThat(stats1.wins()).isEqualTo(0);
        assertThat(stats1.winRatePercent()).isEqualTo(0);

        // Verify MatchPlayer entries
        List<MatchPlayer> matches = matchPlayerRepository.findByUser(u1);
        assertThat(matches).hasSize(1);
        assertThat(matches.get(0).getResult()).isEqualTo(MatchResult.DRAW);
    }
}
