package com.example.khel_club_master_BE.engine;

import java.util.List;
import java.util.Map;

/**
 * Pure Java interface for a board-game engine.
 * No Spring dependencies — engines are instantiated directly by GameSessionService.
 * Ludo, Chess, and Carrom engines will implement this same interface.
 */
public interface GameEngine {

    /**
     * Returns the JSON-serialisable initial state for a fresh game.
     *
     * @param players ordered list of session players (slot → userId mapping)
     */
    Object initialState(List<SessionPlayer> players);

    /**
     * Applies one player action to the given state and returns the result.
     *
     * @param stateJson     JSON string of the current state (as persisted in DB)
     * @param playerIndex   index of the acting player
     * @param action        action parameters (e.g. {"type":"ROLL"})
     * @return ActionResult containing the new serialisable state and the list of events
     */
    ActionResult applyAction(String stateJson, int playerIndex, Map<String, Object> action);

    // ── Shared types ──────────────────────────────────────────────────────────

    record SessionPlayer(int slot, Long userId, String name, String avatarId) {}

    record ActionResult(Object newState, List<GameEvent> events) {}

    /**
     * Describes one discrete event within a turn (e.g. a single dice roll + move).
     * {@code via} is "LADDER", "SNAKE", or null.
     * {@code winner} is the playerIndex of the winner, or null if the game continues.
     */
    record GameEvent(
            int playerIndex,
            int roll,
            int from,
            int to,
            String via,
            boolean extraTurn,
            Integer winner
    ) {}
}
