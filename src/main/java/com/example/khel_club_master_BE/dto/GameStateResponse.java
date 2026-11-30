package com.example.khel_club_master_BE.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/**
 * Full game state payload – returned from REST and broadcast over STOMP.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record GameStateResponse(
        String roomCode,
        String game,
        String status,          // ACTIVE | FINISHED
        long version,
        List<PlayerState> players,
        int currentPlayerIndex,
        Integer lastRoll,
        LastEvent lastEvent,
        Instant turnDeadline,
        Integer winnerIndex,
        LudoStateResponse ludoState,
        ChessStateResponse chessState
) {
    public GameStateResponse(
            String roomCode,
            String game,
            String status,
            long version,
            List<PlayerState> players,
            int currentPlayerIndex,
            Integer lastRoll,
            LastEvent lastEvent,
            Instant turnDeadline,
            Integer winnerIndex
    ) {
        this(roomCode, game, status, version, players, currentPlayerIndex, lastRoll, lastEvent, turnDeadline, winnerIndex, null, null);
    }

    public GameStateResponse(
            String roomCode,
            String game,
            String status,
            long version,
            List<PlayerState> players,
            int currentPlayerIndex,
            Integer lastRoll,
            LastEvent lastEvent,
            Instant turnDeadline,
            Integer winnerIndex,
            LudoStateResponse ludoState
    ) {
        this(roomCode, game, status, version, players, currentPlayerIndex, lastRoll, lastEvent, turnDeadline, winnerIndex, ludoState, null);
    }

    public record PlayerState(
            int slot,
            Long userId,
            String name,
            String avatarId,
            int position,
            boolean forfeited
    ) {}

    public record LastEvent(
            int playerIndex,
            int roll,
            int from,
            int to,
            String via,
            boolean extraTurn,
            Integer winner
    ) {}

    public record LudoStateResponse(
            String phase,                       // "ROLL" | "SELECT"
            List<List<Integer>> tokenProgress, // [playerIndex][tokenId] -> 0..57
            List<Integer> movableTokenIds,     // e.g. [0, 2] during SELECT
            int consecutiveSixes
    ) {}

    public record ChessStateResponse(
            String fen,
            List<String> moves,                 // SAN list
            LastChessMove lastMove,             // {from, to, san, capture, promotion}
            boolean inCheck,
            int whiteSlot,                      // 0 or 1
            long whiteTimeMs,                   // remaining time in ms
            long blackTimeMs,                   // remaining time in ms
            long serverTime,                    // epoch ms
            Integer pendingDrawOfferSlot,       // slot of player who offered draw, or null
            String result,                      // "WHITE_WINS" | "BLACK_WINS" | "DRAW" | null
            String reason                       // "CHECKMATE" | "RESIGNATION" | "TIMEOUT" | "STALEMATE" | "INSUFFICIENT_MATERIAL" | "REPETITION" | "FIFTY_MOVE" | "AGREEMENT" | "FORFEIT" | null
    ) {}

    public record LastChessMove(
            String from,
            String to,
            String san,
            boolean capture,
            String promotion
    ) {}
}
