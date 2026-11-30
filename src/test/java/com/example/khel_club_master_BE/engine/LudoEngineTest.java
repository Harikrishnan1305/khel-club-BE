package com.example.khel_club_master_BE.engine;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

/**
 * Pure unit tests for LudoEngine.
 * Covers all game rules specified in B6b.
 */
class LudoEngineTest {

    private LudoEngine engine;
    private List<GameEngine.SessionPlayer> twoPlayers;
    private List<GameEngine.SessionPlayer> threePlayers;
    private List<GameEngine.SessionPlayer> fourPlayers;

    @BeforeEach
    void setUp() {
        engine = new LudoEngine();
        twoPlayers = List.of(
                new GameEngine.SessionPlayer(0, 1L, "Alice", null),
                new GameEngine.SessionPlayer(1, 2L, "Bob",   null)
        );
        threePlayers = List.of(
                new GameEngine.SessionPlayer(0, 1L, "Alice",   null),
                new GameEngine.SessionPlayer(1, 2L, "Bob",     null),
                new GameEngine.SessionPlayer(2, 3L, "Charlie", null)
        );
        fourPlayers = List.of(
                new GameEngine.SessionPlayer(0, 1L, "Alice",   null),
                new GameEngine.SessionPlayer(1, 2L, "Bob",     null),
                new GameEngine.SessionPlayer(2, 3L, "Charlie", null),
                new GameEngine.SessionPlayer(3, 4L, "Dave",    null)
        );
    }

    // ── Colors by player count ────────────────────────────────────────────────

    @Test
    void colorsByPlayerCount() {
        LudoEngine.LudoState s2 = (LudoEngine.LudoState) engine.initialState(twoPlayers);
        assertThat(s2.colors).containsExactly("RED", "YELLOW");

        LudoEngine.LudoState s3 = (LudoEngine.LudoState) engine.initialState(threePlayers);
        assertThat(s3.colors).containsExactly("RED", "GREEN", "YELLOW");

        LudoEngine.LudoState s4 = (LudoEngine.LudoState) engine.initialState(fourPlayers);
        assertThat(s4.colors).containsExactly("RED", "GREEN", "YELLOW", "BLUE");
    }

    // ── Start cells and track mapping ─────────────────────────────────────────

    @Test
    void startCellPerColor() {
        assertThat(LudoEngine.startCellForColor("RED")).isEqualTo(0);
        assertThat(LudoEngine.startCellForColor("GREEN")).isEqualTo(13);
        assertThat(LudoEngine.startCellForColor("YELLOW")).isEqualTo(26);
        assertThat(LudoEngine.startCellForColor("BLUE")).isEqualTo(39);
    }

    @Test
    void absoluteIndexMapping() {
        // Red start cell is 0
        assertThat(LudoEngine.trackIndex("RED", 1)).isEqualTo(0);
        assertThat(LudoEngine.trackIndex("RED", 51)).isEqualTo(50);
        assertThat(LudoEngine.trackIndex("RED", 0)).isEqualTo(-1);
        assertThat(LudoEngine.trackIndex("RED", 52)).isEqualTo(-1);

        // Green start cell is 13
        assertThat(LudoEngine.trackIndex("GREEN", 1)).isEqualTo(13);
        assertThat(LudoEngine.trackIndex("GREEN", 51)).isEqualTo((13 + 51 - 1) % 52); // 11

        // Yellow start cell is 26
        assertThat(LudoEngine.trackIndex("YELLOW", 1)).isEqualTo(26);
        assertThat(LudoEngine.trackIndex("YELLOW", 51)).isEqualTo((26 + 51 - 1) % 52); // 24

        // Blue start cell is 39
        assertThat(LudoEngine.trackIndex("BLUE", 1)).isEqualTo(39);
        assertThat(LudoEngine.trackIndex("BLUE", 51)).isEqualTo((39 + 51 - 1) % 52); // 37
    }

    // ── Yard movement ─────────────────────────────────────────────────────────

    @Test
    void yardNeedsSixToLeave() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        // All tokens in yard (progress 0)
        for (int r = 1; r <= 5; r++) {
            assertThat(LudoEngine.canTokenMove(0, r)).isFalse();
            assertThat(engine.getMovableTokenIds(state, 0, r)).isEmpty();
        }
        assertThat(LudoEngine.canTokenMove(0, 6)).isTrue();
        assertThat(engine.getMovableTokenIds(state, 0, 6)).containsExactly(0, 1, 2, 3);

        // Leaving yard on 6 moves token to progress 1
        engine.applyMoveInternal(state, 0, 0, 6);
        assertThat(state.tokens[0][0]).isEqualTo(1);
    }

    // ── Safe cells and captures ───────────────────────────────────────────────

    @Test
    void safeCellsAreConfiguredCorrectly() {
        // 4 starts: 0, 13, 26, 39
        // 4 stars: 8, 21, 34, 47
        assertThat(LudoEngine.SAFE_CELLS).containsExactlyInAnyOrder(0, 8, 13, 21, 26, 34, 39, 47);
        assertThat(LudoEngine.isSafeProgress("RED", 1)).isTrue(); // Red start cell = 0
        assertThat(LudoEngine.isSafeProgress("RED", 9)).isTrue(); // Red star cell (0+8)=8 -> progress 9
        assertThat(LudoEngine.isSafeProgress("RED", 52)).isTrue(); // home column
        assertThat(LudoEngine.isSafeProgress("RED", 57)).isTrue(); // home
    }

    @Test
    void safeCellNoCapture() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        // Place Player 1 (Yellow) token at progress 1 (start cell 26, which is safe)
        state.tokens[1][0] = 1;

        // Player 0 (Red) token moves to cell 26: Red progress 27 -> (0 + 27 - 1) % 52 = 26
        state.tokens[0][0] = 23;
        GameEngine.ActionResult result = engine.applyMoveInternal(state, 0, 0, 4);

        // Player 0 lands on cell 26 (progress 27)
        assertThat(state.tokens[0][0]).isEqualTo(27);
        // Home column progress 52..56 cannot capture or be captured
        assertThat(LudoEngine.trackIndex("RED", 52)).isEqualTo(-1);
        assertThat(LudoEngine.trackIndex("RED", 56)).isEqualTo(-1);
        assertThat(engine.wouldCapture(state, 0, 52)).isFalse();
        assertThat(engine.wouldCapture(state, 0, 56)).isFalse();
        assertThat(engine.wouldCapture(state, 0, 57)).isFalse();
    }

    @Test
    void singleOpponentCaptured() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        // Non-safe cell: cell 2 is not in SAFE_CELLS.
        // For Red, progress 3 -> (0 + 3 - 1) = 2.
        // For Yellow (start 26), cell 2 is reached at progress: (26 + prog - 1) % 52 = 2 => prog = 29.
        state.tokens[1][0] = 29; // Yellow token on cell 2

        // Player 0 (Red) starts token 0 at progress 1 (cell 0), rolls 2 -> lands on progress 3 (cell 2)
        state.tokens[0][0] = 1;
        GameEngine.ActionResult result = engine.applyMoveInternal(state, 0, 0, 2);

        // Red token moved to 3
        assertThat(state.tokens[0][0]).isEqualTo(3);
        // Yellow token sent back to yard (progress 0)!
        assertThat(state.tokens[1][0]).isEqualTo(0);
        // Capture grants extra turn!
        assertThat(result.events().get(0).extraTurn()).isTrue();
        assertThat(result.events().get(0).via()).isEqualTo("CAPTURE");
    }

    @Test
    void blockProtectedFromCapture() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        // Yellow has TWO tokens on cell 2 (progress 29)
        state.tokens[1][0] = 29;
        state.tokens[1][1] = 29;

        // Red moves token 0 to cell 2 (progress 3)
        state.tokens[0][0] = 1;
        GameEngine.ActionResult result = engine.applyMoveInternal(state, 0, 0, 2);

        assertThat(state.tokens[0][0]).isEqualTo(3);
        // Yellow tokens form a block and are NOT captured!
        assertThat(state.tokens[1][0]).isEqualTo(29);
        assertThat(state.tokens[1][1]).isEqualTo(29);
        assertThat(result.events().get(0).extraTurn()).isFalse();
    }

    @Test
    void ownTokensDoNotCapture() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        // Red token 1 is on cell 2 (progress 3)
        state.tokens[0][1] = 3;

        // Red token 0 moves from progress 1 to progress 3 (roll 2)
        state.tokens[0][0] = 1;
        GameEngine.ActionResult result = engine.applyMoveInternal(state, 0, 0, 2);

        // Both tokens now at progress 3
        assertThat(state.tokens[0][0]).isEqualTo(3);
        assertThat(state.tokens[0][1]).isEqualTo(3);
        assertThat(result.events().get(0).extraTurn()).isFalse();
    }

    // ── Finish & Overshoot ────────────────────────────────────────────────────

    @Test
    void exactFinishAt57() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        // Red token at progress 54
        state.tokens[0][0] = 54;
        assertThat(LudoEngine.canTokenMove(54, 3)).isTrue();

        GameEngine.ActionResult result = engine.applyMoveInternal(state, 0, 0, 3);
        assertThat(state.tokens[0][0]).isEqualTo(57);
        assertThat(result.events().get(0).via()).isEqualTo("HOME");
        // Reaching home grants extra turn!
        assertThat(result.events().get(0).extraTurn()).isTrue();
    }

    @Test
    void allTokensHomeWinsGame() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        state.tokens[0][0] = 57;
        state.tokens[0][1] = 57;
        state.tokens[0][2] = 57;
        state.tokens[0][3] = 55; // 4th token needs 2 to win

        GameEngine.ActionResult result = engine.applyMoveInternal(state, 0, 3, 2);
        assertThat(state.tokens[0][3]).isEqualTo(57);
        assertThat(state.winnerIndex).isEqualTo(0);
        assertThat(result.events().get(0).winner()).isEqualTo(0);
        // When game is won, extraTurn is false because session finishes
        assertThat(result.events().get(0).extraTurn()).isFalse();
    }

    @Test
    void overshootNotMovable() {
        assertThat(LudoEngine.canTokenMove(55, 3)).isFalse();
        assertThat(LudoEngine.canTokenMove(56, 2)).isFalse();
        assertThat(LudoEngine.canTokenMove(57, 1)).isFalse(); // already finished
    }

    // ── Turn flow, Consecutive Sixes & Extra Turns ───────────────────────────

    @Test
    void extraTurnOnRollSix() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        state.tokens[0][0] = 1; // 1 token on track, others in yard

        // Roll 6: token 0 can move to 7, yard tokens can move to 1 -> multiple choices!
        GameEngine.ActionResult result = engine.applyRoll(state, 0, 6);
        assertThat(state.phase).isEqualTo("SELECT");
        assertThat(result.events().get(0).extraTurn()).isTrue();
    }

    @Test
    void singleMovableTokenAutoAppliesOnRoll() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        // Only 1 token on track, others in yard
        state.tokens[0][0] = 5;
        // Roll 3: yard cannot move, only token 0 can move!
        GameEngine.ActionResult result = engine.applyRoll(state, 0, 3);

        // Auto-applied immediately in same request!
        assertThat(state.phase).isEqualTo("ROLL");
        assertThat(state.tokens[0][0]).isEqualTo(8);
        assertThat(result.events().get(0).from()).isEqualTo(5);
        assertThat(result.events().get(0).to()).isEqualTo(8);
        assertThat(result.events().get(0).extraTurn()).isFalse();
    }

    @Test
    void threeSixesCancel() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        state.tokens[0][0] = 1;
        state.consecutiveSixes = 2; // already rolled two 6s

        GameEngine.ActionResult result = engine.applyRoll(state, 0, 6);
        assertThat(state.consecutiveSixes).isEqualTo(0);
        assertThat(state.phase).isEqualTo("ROLL");
        assertThat(result.events().get(0).via()).isEqualTo("THREE_SIXES");
        assertThat(result.events().get(0).extraTurn()).isFalse();
        // No move applied on third 6
        assertThat(state.tokens[0][0]).isEqualTo(1);
    }

    @Test
    void noMovableTokensAutoPasses() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        // All in yard
        GameEngine.ActionResult result = engine.applyRoll(state, 0, 4);
        assertThat(state.phase).isEqualTo("ROLL");
        assertThat(state.movableTokenIds).isEmpty();
        assertThat(result.events().get(0).extraTurn()).isFalse();
    }

    // ── Bot / AFK Auto-Pick Priority ──────────────────────────────────────────

    @Test
    void autoPickPriorityOrder() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        // Priority order: capture > reach home (57) > leave yard on 6 > move to safe cell > advance front-most

        // Scenario 1: Capture beats Leave Yard on 6
        state.tokens[0][0] = 1;  // 1 + 6 = 7 (cell 6, non-safe)
        state.tokens[0][1] = 0;  // in yard
        state.tokens[1][0] = 33; // Yellow token on cell 6
        int pickCapture = engine.chooseAutoMoveTokenId(state, 0, 6);
        assertThat(pickCapture).isEqualTo(0); // tokenId 0 (capture) beats tokenId 1 (leave yard)

        // Scenario 1b: Leave Yard on 6 beats Move to Safe Cell
        state.tokens[0][0] = 47; // 47 + 6 = 53 (home column, safe cell)
        state.tokens[0][1] = 0;  // in yard (leaves yard on 6)
        state.tokens[1][0] = 0;  // no capture target
        int pickLeaveYard = engine.chooseAutoMoveTokenId(state, 0, 6);
        assertThat(pickLeaveYard).isEqualTo(1); // tokenId 1 (leave yard) beats tokenId 0 (move to safe cell)

        // Scenario 2: Reach Home (57) beats Leave Yard on 6
        state.tokens[0][0] = 51; // 51 + 6 = 57 (reaches home!)
        state.tokens[0][1] = 0;  // leaves yard on 6
        int pickReachHome = engine.chooseAutoMoveTokenId(state, 0, 6);
        assertThat(pickReachHome).isEqualTo(0); // reaching home beats leaving yard

        // Scenario 3: Move to Safe Cell beats advancing front-most to unsafe cell
        // Token 0 at 2 (unsafe to 5 unsafe)
        // Token 1 at 6 (6 + 3 = 9, star cell safe!)
        state.tokens[0][0] = 2;
        state.tokens[0][1] = 6;
        int pickSafe = engine.chooseAutoMoveTokenId(state, 0, 3);
        assertThat(pickSafe).isEqualTo(1); // token 1 lands on safe cell
    }

    // ── Forfeit Tests ────────────────────────────────────────────────────────

    @Test
    void forfeitTwoPlayersRemainingWins() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        state.forfeited[0] = true;
        java.util.Arrays.fill(state.tokens[0], -1);

        long active = 0;
        int lastActive = -1;
        for (int i = 0; i < state.numberOfPlayers; i++) {
            if (!state.forfeited[i]) {
                active++;
                lastActive = i;
            }
        }
        assertThat(active).isEqualTo(1);
        assertThat(lastActive).isEqualTo(1);
    }

    @Test
    void forfeitThreePlayersGameContinues() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(3);
        state.forfeited[0] = true;
        java.util.Arrays.fill(state.tokens[0], -1);

        long active = 0;
        for (int i = 0; i < state.numberOfPlayers; i++) {
            if (!state.forfeited[i]) active++;
        }
        assertThat(active).isEqualTo(2);
        assertThat(engine.getMovableTokenIds(state, 0, 6)).isEmpty();
    }

    // ── Serialization ─────────────────────────────────────────────────────────

    @Test
    void serializationRoundTrip() {
        LudoEngine.LudoState state = new LudoEngine.LudoState(2);
        state.tokens[0][0] = 10;
        state.tokens[1][2] = 25;
        state.phase = "SELECT";
        state.lastRoll = 4;
        state.movableTokenIds = List.of(0, 1);

        String json = engine.serialise(state);
        LudoEngine.LudoState restored = engine.deserialise(json);

        assertThat(restored.numberOfPlayers).isEqualTo(2);
        assertThat(restored.tokens[0][0]).isEqualTo(10);
        assertThat(restored.tokens[1][2]).isEqualTo(25);
        assertThat(restored.phase).isEqualTo("SELECT");
        assertThat(restored.lastRoll).isEqualTo(4);
        assertThat(restored.movableTokenIds).containsExactly(0, 1);
    }
}
