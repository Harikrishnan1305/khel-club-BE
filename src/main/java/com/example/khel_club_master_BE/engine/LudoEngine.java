package com.example.khel_club_master_BE.engine;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.util.*;

/**
 * Server-authoritative Ludo engine.
 * Pure Java, no Spring dependencies.
 *
 * Rules mirror the offline phone version:
 * - 4 tokens per player.
 * - Colors by slot:
 *     2 players: Red (slot 0), Yellow (slot 1)
 *     3 players: Red, Green, Yellow
 *     4 players: Red, Green, Yellow, Blue
 * - Main track: 52 cells (indices 0..51 clockwise).
 *   Start cell per color: Red 0, Green 13, Yellow 26, Blue 39.
 * - Safe cells: 4 start cells and 4 star cells 8 steps after each start:
 *   {0, 8, 13, 21, 26, 34, 39, 47}. Home column (52..56) and finished (57) are also safe.
 * - Token progress: 0 = yard, 1..51 = main track, 52..56 = home column, 57 = finished.
 * - Yard exit requires roll of 6 (goes to progress 1).
 * - Exact roll required to reach 57 (overshoot cannot move).
 * - Capture: landing on non-safe track cell holding exactly 1 opponent token of one color sends it back to yard.
 *   2 or more same-color opponent tokens form a block and cannot be captured.
 * - Extra turn on: rolling 6, capture, reaching 57.
 * - Three consecutive 6s cancel the turn (turn passes to next player).
 * - No movable token: turn auto-passes.
 * - If exactly 1 token is movable on roll: server auto-applies move immediately.
 * - If 2+ tokens are movable on roll: phase becomes SELECT.
 * - Winner: first player with all 4 tokens at 57.
 */
public class LudoEngine implements GameEngine {

    public static final int TRACK_LENGTH = 52;
    public static final int FINISH_PROGRESS = 57;
    public static final int TOKENS_PER_PLAYER = 4;

    public static final Set<Integer> SAFE_CELLS = Set.of(0, 8, 13, 21, 26, 34, 39, 47);

    private static final SecureRandom RNG = new SecureRandom();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ── State POJO ────────────────────────────────────────────────────────────

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LudoState {
        public int numberOfPlayers;
        public String[] colors;
        /** tokens[playerIndex][tokenId] = progress 0..57 (-1 if forfeited) */
        public int[][] tokens;
        public String phase = "ROLL"; // "ROLL" | "SELECT"
        public int lastRoll;
        public List<Integer> movableTokenIds = new ArrayList<>();
        public int consecutiveSixes;
        public int[] consecutiveAutoPlays;
        public boolean[] forfeited;
        public int winnerIndex = -1;

        public LudoState() {}

        public LudoState(int numberOfPlayers) {
            this.numberOfPlayers = numberOfPlayers;
            this.colors = switch (numberOfPlayers) {
                case 2 -> new String[]{"RED", "YELLOW"};
                case 3 -> new String[]{"RED", "GREEN", "YELLOW"};
                case 4 -> new String[]{"RED", "GREEN", "YELLOW", "BLUE"};
                default -> throw new IllegalArgumentException("Unsupported player count for Ludo: " + numberOfPlayers);
            };
            this.tokens = new int[numberOfPlayers][TOKENS_PER_PLAYER];
            this.consecutiveAutoPlays = new int[numberOfPlayers];
            this.forfeited = new boolean[numberOfPlayers];
            this.phase = "ROLL";
            this.winnerIndex = -1;
            this.movableTokenIds = new ArrayList<>();
        }
    }

    // ── Board Math & Helpers ──────────────────────────────────────────────────

    public static int startCellForColor(String color) {
        return switch (color.toUpperCase()) {
            case "RED" -> 0;
            case "GREEN" -> 13;
            case "YELLOW" -> 26;
            case "BLUE" -> 39;
            default -> throw new IllegalArgumentException("Unknown color: " + color);
        };
    }

    /**
     * Absolute main track index (0..51) for a token's progress.
     * Returns -1 if the token is in yard (<1) or in home column / finished (>51).
     */
    public static int trackIndex(String color, int progress) {
        if (progress < 1 || progress > 51) return -1;
        int start = startCellForColor(color);
        return (start + progress - 1) % TRACK_LENGTH;
    }

    public static boolean isSafeProgress(String color, int progress) {
        if (progress >= 52) return true;
        int ti = trackIndex(color, progress);
        return ti != -1 && SAFE_CELLS.contains(ti);
    }

    public static boolean canTokenMove(int progress, int roll) {
        if (progress == 0) {
            return roll == 6;
        }
        if (progress >= 1 && progress < FINISH_PROGRESS) {
            return progress + roll <= FINISH_PROGRESS;
        }
        return false;
    }

    public List<Integer> getMovableTokenIds(LudoState state, int playerIndex, int roll) {
        List<Integer> list = new ArrayList<>();
        if (state.forfeited != null && state.forfeited[playerIndex]) return list;
        for (int t = 0; t < TOKENS_PER_PLAYER; t++) {
            if (canTokenMove(state.tokens[playerIndex][t], roll)) {
                list.add(t);
            }
        }
        return list;
    }

    // ── GameEngine Contract ───────────────────────────────────────────────────

    @Override
    public Object initialState(List<SessionPlayer> players) {
        return new LudoState(players.size());
    }

    @Override
    public ActionResult applyAction(String stateJson, int playerIndex, Map<String, Object> action) {
        LudoState state = deserialise(stateJson);
        String type = String.valueOf(action.getOrDefault("type", "")).toUpperCase();

        if ("ROLL".equals(type)) {
            if (!"ROLL".equals(state.phase)) {
                throw new IllegalArgumentException("Cannot roll in phase: " + state.phase);
            }
            int roll = RNG.nextInt(6) + 1;
            return applyRoll(state, playerIndex, roll);
        } else if ("MOVE".equals(type)) {
            if (!"SELECT".equals(state.phase)) {
                throw new IllegalArgumentException("Cannot move in phase: " + state.phase);
            }
            Object tokenIdObj = action.get("tokenId");
            if (tokenIdObj == null) {
                throw new IllegalArgumentException("Missing tokenId for MOVE action");
            }
            int tokenId = ((Number) tokenIdObj).intValue();
            if (tokenId < 0 || tokenId >= TOKENS_PER_PLAYER) {
                throw new IllegalArgumentException("Invalid tokenId: " + tokenId);
            }
            if (!state.movableTokenIds.contains(tokenId)) {
                throw new IllegalArgumentException("Token " + tokenId + " is not movable");
            }
            return applyMoveInternal(state, playerIndex, tokenId, state.lastRoll);
        } else {
            throw new IllegalArgumentException("Unsupported action type: " + type);
        }
    }

    // ── Core Engine Logic ─────────────────────────────────────────────────────

    public ActionResult applyRoll(LudoState state, int playerIndex, int roll) {
        state.lastRoll = roll;

        // Check 3 consecutive sixes
        int sixes = (roll == 6) ? state.consecutiveSixes + 1 : 0;
        if (sixes >= 3) {
            state.consecutiveSixes = 0;
            state.phase = "ROLL";
            state.movableTokenIds = Collections.emptyList();
            GameEvent event = new GameEvent(playerIndex, roll, 0, 0, "THREE_SIXES", false, null);
            return new ActionResult(state, List.of(event));
        }
        state.consecutiveSixes = sixes;

        List<Integer> movable = getMovableTokenIds(state, playerIndex, roll);
        state.movableTokenIds = movable;

        if (movable.isEmpty()) {
            // Turn auto-passes
            state.phase = "ROLL";
            state.consecutiveSixes = 0;
            GameEvent event = new GameEvent(playerIndex, roll, 0, 0, null, false, null);
            return new ActionResult(state, List.of(event));
        } else if (movable.size() == 1) {
            // Exactly 1 movable token: auto-apply immediately in same request
            int tokenId = movable.get(0);
            return applyMoveInternal(state, playerIndex, tokenId, roll);
        } else {
            // 2 or more: enter SELECT phase
            state.phase = "SELECT";
            GameEvent event = new GameEvent(playerIndex, roll, 0, 0, "SELECT", true, null);
            return new ActionResult(state, List.of(event));
        }
    }

    public ActionResult applyMoveInternal(LudoState state, int playerIndex, int tokenId, int roll) {
        int from = state.tokens[playerIndex][tokenId];
        int to = (from == 0) ? 1 : from + roll;
        state.tokens[playerIndex][tokenId] = to;

        boolean captured = checkAndApplyCapture(state, playerIndex, to);
        boolean reachedHome = (to == FINISH_PROGRESS);

        // Win check: all 4 tokens at FINISH_PROGRESS
        int homeCount = 0;
        for (int t = 0; t < TOKENS_PER_PLAYER; t++) {
            if (state.tokens[playerIndex][t] == FINISH_PROGRESS) homeCount++;
        }
        if (homeCount == TOKENS_PER_PLAYER) {
            state.winnerIndex = playerIndex;
        }

        boolean extraTurn = (roll == 6 || captured || reachedHome) && (state.winnerIndex < 0);

        state.phase = "ROLL";
        state.movableTokenIds = Collections.emptyList();
        if (!extraTurn) {
            state.consecutiveSixes = 0;
        }

        String via = null;
        if (captured) via = "CAPTURE";
        else if (reachedHome) via = "HOME";
        else if (from == 0) via = "LEAVE_YARD";

        GameEvent event = new GameEvent(
                playerIndex,
                roll,
                from,
                to,
                via,
                extraTurn,
                state.winnerIndex >= 0 ? state.winnerIndex : null
        );

        return new ActionResult(state, List.of(event));
    }

    private boolean checkAndApplyCapture(LudoState state, int playerIndex, int to) {
        boolean capturedAny = false;
        if (to >= 1 && to <= 51) {
            int ti = trackIndex(state.colors[playerIndex], to);
            if (!SAFE_CELLS.contains(ti)) {
                for (int p = 0; p < state.numberOfPlayers; p++) {
                    if (p == playerIndex || state.forfeited[p]) continue;

                    List<Integer> tokensAtCell = new ArrayList<>();
                    for (int t = 0; t < TOKENS_PER_PLAYER; t++) {
                        int prog = state.tokens[p][t];
                        if (prog >= 1 && prog <= 51 && trackIndex(state.colors[p], prog) == ti) {
                            tokensAtCell.add(t);
                        }
                    }
                    // Exactly 1 opponent token of one color is captured.
                    // 2 or more forms a block and is protected.
                    if (tokensAtCell.size() == 1) {
                        int capturedTokenId = tokensAtCell.get(0);
                        state.tokens[p][capturedTokenId] = 0;
                        capturedAny = true;
                    }
                }
            }
        }
        return capturedAny;
    }

    public boolean wouldCapture(LudoState state, int playerIndex, int to) {
        if (to < 1 || to > 51) return false;
        int ti = trackIndex(state.colors[playerIndex], to);
        if (SAFE_CELLS.contains(ti)) return false;

        for (int p = 0; p < state.numberOfPlayers; p++) {
            if (p == playerIndex || state.forfeited[p]) continue;
            int count = 0;
            for (int t = 0; t < TOKENS_PER_PLAYER; t++) {
                int prog = state.tokens[p][t];
                if (prog >= 1 && prog <= 51 && trackIndex(state.colors[p], prog) == ti) {
                    count++;
                }
            }
            if (count == 1) {
                return true;
            }
        }
        return false;
    }

    // ── Bot / AFK Auto-Pick Priority ──────────────────────────────────────────

    /**
     * Bot priority: capture > reach home (57) > leave yard on 6 > move to safe cell > advance front-most token.
     * Ties broken by lowest tokenId (0..3).
     */
    public int chooseAutoMoveTokenId(LudoState state, int playerIndex, int roll) {
        List<Integer> movable = getMovableTokenIds(state, playerIndex, roll);
        if (movable.isEmpty()) return -1;

        int bestTokenId = movable.get(0);
        int bestScore = -1;

        for (int tokenId : movable) {
            int from = state.tokens[playerIndex][tokenId];
            int to = (from == 0) ? 1 : from + roll;

            boolean capture = wouldCapture(state, playerIndex, to);
            boolean reachedHome = (to == FINISH_PROGRESS);
            boolean leftYard = (from == 0);
            boolean safeCell = isSafeProgress(state.colors[playerIndex], to) && to < FINISH_PROGRESS;

            int score;
            if (capture) {
                score = 50000 + from;
            } else if (reachedHome) {
                score = 40000 + from;
            } else if (leftYard) {
                score = 30000;
            } else if (safeCell) {
                score = 20000 + from;
            } else {
                score = 10000 + from;
            }

            if (score > bestScore) {
                bestScore = score;
                bestTokenId = tokenId;
            }
        }
        return bestTokenId;
    }

    /**
     * Used by AFK turn timer when phase is ROLL.
     * Rolls dice; if result has multiple movable tokens, auto-picks with bot priority.
     */
    public ActionResult autoRollAndPick(LudoState state, int playerIndex) {
        if (!"ROLL".equals(state.phase)) {
            throw new IllegalStateException("Cannot auto-roll in phase: " + state.phase);
        }
        int roll = RNG.nextInt(6) + 1;
        ActionResult result = applyRoll(state, playerIndex, roll);
        LudoState newState = (LudoState) result.newState();
        if ("SELECT".equals(newState.phase)) {
            int bestTokenId = chooseAutoMoveTokenId(newState, playerIndex, newState.lastRoll);
            return applyMoveInternal(newState, playerIndex, bestTokenId, newState.lastRoll);
        }
        return result;
    }

    // ── (De)serialisation helpers ─────────────────────────────────────────────

    public LudoState deserialise(String json) {
        try {
            return MAPPER.readValue(json, LudoState.class);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialise LudoState: " + e.getMessage(), e);
        }
    }

    public String serialise(Object state) {
        try {
            return MAPPER.writeValueAsString(state);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialise LudoState: " + e.getMessage(), e);
        }
    }

    public static String toJson(Object obj) {
        try {
            return MAPPER.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialise game state: " + e.getMessage(), e);
        }
    }

    public static Map<String, Object> fromJson(String json) {
        try {
            return MAPPER.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialise action: " + e.getMessage(), e);
        }
    }
}
