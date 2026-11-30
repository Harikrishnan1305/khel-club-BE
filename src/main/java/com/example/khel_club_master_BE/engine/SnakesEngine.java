package com.example.khel_club_master_BE.engine;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.util.*;

/**
 * Server-authoritative Snakes & Ladders engine.
 * Rules mirror the phone-side logic exactly.
 *
 * Board: 1–100.
 * Ladders: 3→22, 8→30, 28→55, 58→77
 * Snakes:  52→31, 65→44, 97→74
 * Exact roll needed to reach 100 (overshoot = stay).
 * Rolling 6 grants an extra turn (currentPlayerIndex unchanged).
 * First player to reach exactly 100 wins.
 */
public class SnakesEngine implements GameEngine {

    // ── Board constants ───────────────────────────────────────────────────────

    private static final Map<Integer, Integer> LADDERS = Map.of(
            3, 22,
            8, 30,
            28, 55,
            58, 77
    );

    private static final Map<Integer, Integer> SNAKES = Map.of(
            52, 31,
            65, 44,
            97, 74
    );

    private static final SecureRandom RNG = new SecureRandom();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ── State POJO (serialised as JSON) ──────────────────────────────────────

    /**
     * Mutable game state; serialised to / deserialised from {@code game_sessions.state_json}.
     * Uses public fields for simple Jackson (de)serialisation without annotations.
     */
    public static class SnakesState {
        /** positions[i] = current cell (1–100) for player i; 0 = not yet moved. */
        public int[] positions;
        /** consecutiveAutoPlays[i] = how many times in a row the timer auto-rolled for player i. */
        public int[] consecutiveAutoPlays;
        /** forfeited[i] = true if the player has been removed from the game. */
        public boolean[] forfeited;
        /** Index of the winning player, or -1 while still in progress. */
        public int winnerIndex = -1;
        /** numberOfPlayers — stored so engines don't need extra context. */
        public int numberOfPlayers;

        /** No-arg constructor required by Jackson. */
        public SnakesState() {}

        public SnakesState(int numberOfPlayers) {
            this.numberOfPlayers = numberOfPlayers;
            this.positions = new int[numberOfPlayers];
            this.consecutiveAutoPlays = new int[numberOfPlayers];
            this.forfeited = new boolean[numberOfPlayers];
            Arrays.fill(positions, 0); // 0 = not on board yet
        }
    }

    // ── GameEngine contract ───────────────────────────────────────────────────

    @Override
    public Object initialState(List<SessionPlayer> players) {
        return new SnakesState(players.size());
    }

    /**
     * Applies a "ROLL" action.
     * Returns the new state and a single {@link GameEvent} describing the move.
     * Throws {@link IllegalArgumentException} for unknown action types.
     */
    @Override
    public ActionResult applyAction(String stateJson, int playerIndex, Map<String, Object> action) {
        String type = String.valueOf(action.getOrDefault("type", "ROLL")).toUpperCase();
        if (!"ROLL".equals(type)) {
            throw new IllegalArgumentException("SnakesEngine only supports action type ROLL, got: " + type);
        }

        SnakesState state = deserialise(stateJson);

        int roll = RNG.nextInt(6) + 1; // 1–6
        int from = state.positions[playerIndex];
        int raw  = from + roll;

        int to;
        String via = null;

        if (raw > 100) {
            // Overshoot — stay
            to = from;
        } else {
            to = raw;
            if (LADDERS.containsKey(to)) {
                via = "LADDER";
                to  = LADDERS.get(to);
            } else if (SNAKES.containsKey(to)) {
                via = "SNAKE";
                to  = SNAKES.get(to);
            }
        }

        state.positions[playerIndex] = to;

        boolean extraTurn = (roll == 6) && (to != 100);
        Integer winner = null;

        if (to == 100) {
            state.winnerIndex = playerIndex;
            winner = playerIndex;
        }

        GameEvent event = new GameEvent(playerIndex, roll, from, to, via, extraTurn, winner);
        return new ActionResult(state, List.of(event));
    }

    // ── Package-private helpers (used by service and tests) ──────────────────

    /** Deserialise JSON → SnakesState. Package-private for testing. */
    public SnakesState deserialise(String json) {
        try {
            return MAPPER.readValue(json, SnakesState.class);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialise SnakesState: " + e.getMessage(), e);
        }
    }

    /** Serialise SnakesState → JSON. Package-private for testing. */
    public String serialise(Object state) {
        try {
            return MAPPER.writeValueAsString(state);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialise SnakesState: " + e.getMessage(), e);
        }
    }

    /** Serialise an arbitrary object (used by service to serialise initialState). */
    public static String toJson(Object obj) {
        try {
            return MAPPER.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialise game state: " + e.getMessage(), e);
        }
    }

    /** Read a raw map from JSON (used by service to pass action params). */
    public static Map<String, Object> fromJson(String json) {
        try {
            return MAPPER.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialise action: " + e.getMessage(), e);
        }
    }

    // ── Static accessors for board data (used by tests) ──────────────────────

    public static Map<Integer, Integer> getLadders() { return LADDERS; }
    public static Map<Integer, Integer> getSnakes()  { return SNAKES;  }
}
