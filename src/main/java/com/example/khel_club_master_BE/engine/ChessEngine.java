package com.example.khel_club_master_BE.engine;

import com.example.khel_club_master_BE.dto.GameStateResponse;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.bhlangonijr.chesslib.*;
import com.github.bhlangonijr.chesslib.move.Move;
import com.github.bhlangonijr.chesslib.move.MoveList;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.security.SecureRandom;
import java.util.*;

/**
 * Pure Java server-authoritative engine for 2-player online Chess.
 * Move legality, checks, checkmate, stalemate, insufficient material,
 * repetition, castling, en passant and promotion are all delegated to chesslib.
 */
public class ChessEngine implements GameEngine {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    public static final long INITIAL_CLOCK_MS = 10 * 60 * 1000L; // 10 minutes

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ChessState {
        public int whiteSlot;                                       // 0 or 1
        public String fen;
        @Builder.Default
        public List<String> moves = new ArrayList<>();              // SAN list e.g. ["e4", "e5"]
        @Builder.Default
        public List<String> uciMoves = new ArrayList<>();           // UCI list e.g. ["e2e4", "e7e5"]
        public GameStateResponse.LastChessMove lastMove;
        public boolean inCheck;
        public long whiteRemainingMs;
        public long blackRemainingMs;
        public long turnStartedAtEpochMs;
        public Integer pendingDrawOfferSlot;
        @Builder.Default
        public int[] drawOffersCount = new int[2];
        @Builder.Default
        public boolean[] forfeited = new boolean[2];
        @Builder.Default
        public int winnerIndex = -1;
        public boolean isDraw;
        public String result;                                       // WHITE_WINS, BLACK_WINS, DRAW, null
        public String reason;                                       // CHECKMATE, RESIGNATION, TIMEOUT, STALEMATE, INSUFFICIENT_MATERIAL, REPETITION, FIFTY_MOVE, AGREEMENT, FORFEIT, null
    }

    @Override
    public Object initialState(List<SessionPlayer> players) {
        if (players.size() != 2) {
            throw new IllegalArgumentException("Chess requires exactly 2 players");
        }
        int whiteSlot = RANDOM.nextBoolean() ? 0 : 1;
        Board board = new Board();

        return ChessState.builder()
                .whiteSlot(whiteSlot)
                .fen(board.getFen())
                .moves(new ArrayList<>())
                .uciMoves(new ArrayList<>())
                .lastMove(null)
                .inCheck(false)
                .whiteRemainingMs(INITIAL_CLOCK_MS)
                .blackRemainingMs(INITIAL_CLOCK_MS)
                .turnStartedAtEpochMs(System.currentTimeMillis())
                .pendingDrawOfferSlot(null)
                .drawOffersCount(new int[2])
                .forfeited(new boolean[2])
                .winnerIndex(-1)
                .isDraw(false)
                .result(null)
                .reason(null)
                .build();
    }

    @Override
    public ActionResult applyAction(String stateJson, int playerIndex, Map<String, Object> action) {
        ChessState state = deserialise(stateJson);
        String type = Optional.ofNullable((String) action.get("type"))
                .map(String::toUpperCase)
                .orElseThrow(() -> new IllegalArgumentException("Action type is required"));

        long nowMs = action.containsKey("currentTimeMs")
                ? ((Number) action.get("currentTimeMs")).longValue()
                : System.currentTimeMillis();

        if (playerIndex < 0 || playerIndex > 1) {
            throw new IllegalArgumentException("Invalid player index: " + playerIndex);
        }
        if (state.forfeited[playerIndex]) {
            throw new IllegalArgumentException("You have forfeited this game");
        }
        if (state.result != null) {
            throw new IllegalArgumentException("Game is already finished");
        }

        return switch (type) {
            case "MOVE" -> handleMove(state, playerIndex, action, nowMs);
            case "RESIGN" -> handleResign(state, playerIndex);
            case "OFFER_DRAW" -> handleOfferDraw(state, playerIndex);
            case "ACCEPT_DRAW" -> handleAcceptDraw(state, playerIndex);
            case "DECLINE_DRAW" -> handleDeclineDraw(state, playerIndex);
            default -> throw new IllegalArgumentException("Unknown action type: " + type);
        };
    }

    private ActionResult handleMove(ChessState state, int playerIndex, Map<String, Object> action, long nowMs) {
        Board board = rebuildBoard(state);

        int sideSlot = (board.getSideToMove() == Side.WHITE) ? state.whiteSlot : (1 - state.whiteSlot);
        if (playerIndex != sideSlot) {
            throw new IllegalArgumentException("Not your turn");
        }

        String fromStr = (String) action.get("from");
        String toStr = (String) action.get("to");
        String promotion = (String) action.get("promotion");

        if (fromStr == null || toStr == null || fromStr.isBlank() || toStr.isBlank()) {
            throw new IllegalArgumentException("Illegal move");
        }

        Square fromSquare;
        Square toSquare;
        try {
            fromSquare = Square.fromValue(fromStr.trim().toUpperCase());
            toSquare = Square.fromValue(toStr.trim().toUpperCase());
        } catch (Exception e) {
            throw new IllegalArgumentException("Illegal move");
        }

        Piece pieceAtFrom = board.getPiece(fromSquare);
        Side sideToMove = board.getSideToMove();
        boolean isPawn = pieceAtFrom.getPieceType() == PieceType.PAWN;
        boolean reachesLastRank = (sideToMove == Side.WHITE && toSquare.getRank() == Rank.RANK_8)
                || (sideToMove == Side.BLACK && toSquare.getRank() == Rank.RANK_1);

        if (isPawn && reachesLastRank) {
            if (promotion == null || promotion.isBlank()) {
                throw new IllegalArgumentException("Promotion piece required");
            }
        }

        Piece promoPiece = Piece.NONE;
        if (promotion != null && !promotion.isBlank()) {
            PieceType pt = switch (promotion.trim().toUpperCase()) {
                case "Q" -> PieceType.QUEEN;
                case "R" -> PieceType.ROOK;
                case "B" -> PieceType.BISHOP;
                case "N" -> PieceType.KNIGHT;
                default -> throw new IllegalArgumentException("Illegal move");
            };
            promoPiece = Piece.make(sideToMove, pt);
        }

        Move move = (promoPiece != Piece.NONE)
                ? new Move(fromSquare, toSquare, promoPiece)
                : new Move(fromSquare, toSquare);

        if (!board.legalMoves().contains(move)) {
            throw new IllegalArgumentException("Illegal move");
        }

        // Playing a legal move auto-declines any pending draw offer
        state.pendingDrawOfferSlot = null;

        boolean isCapture = (board.getPiece(toSquare) != Piece.NONE)
                || (isPawn && toSquare == board.getEnPassant() && board.getEnPassant() != Square.NONE);

        String san = computeSan(state, move);

        // Deduct time from moving player
        long elapsed = Math.max(0, nowMs - state.turnStartedAtEpochMs);
        if (playerIndex == state.whiteSlot) {
            state.whiteRemainingMs -= elapsed;
            if (state.whiteRemainingMs <= 0) {
                state.whiteRemainingMs = 0;
                int opponent = 1 - playerIndex;
                state.winnerIndex = opponent;
                state.result = (opponent == state.whiteSlot) ? "WHITE_WINS" : "BLACK_WINS";
                state.reason = "TIMEOUT";
                board.doMove(move);
                updateStatePostMove(state, board, fromStr, toStr, san, isCapture, promoPiece);
                return new ActionResult(state, List.of(new GameEvent(playerIndex, 0, 0, 0, "TIMEOUT", false, opponent)));
            }
        } else {
            state.blackRemainingMs -= elapsed;
            if (state.blackRemainingMs <= 0) {
                state.blackRemainingMs = 0;
                int opponent = 1 - playerIndex;
                state.winnerIndex = opponent;
                state.result = (opponent == state.whiteSlot) ? "WHITE_WINS" : "BLACK_WINS";
                state.reason = "TIMEOUT";
                board.doMove(move);
                updateStatePostMove(state, board, fromStr, toStr, san, isCapture, promoPiece);
                return new ActionResult(state, List.of(new GameEvent(playerIndex, 0, 0, 0, "TIMEOUT", false, opponent)));
            }
        }

        board.doMove(move);
        state.turnStartedAtEpochMs = nowMs;

        String promoChar = promoPiece != Piece.NONE ? promoPiece.getPieceType().name().substring(0, 1).toLowerCase() : "";
        if (promoPiece.getPieceType() == PieceType.KNIGHT) promoChar = "n";
        String uci = fromStr.trim().toLowerCase() + toStr.trim().toLowerCase() + promoChar;
        state.uciMoves.add(uci);
        state.moves.add(san);

        updateStatePostMove(state, board, fromStr, toStr, san, isCapture, promoPiece);

        // Check terminal conditions
        if (board.isMated()) {
            state.winnerIndex = playerIndex;
            state.result = (playerIndex == state.whiteSlot) ? "WHITE_WINS" : "BLACK_WINS";
            state.reason = "CHECKMATE";
        } else if (board.isStaleMate()) {
            state.isDraw = true;
            state.winnerIndex = -1;
            state.result = "DRAW";
            state.reason = "STALEMATE";
        } else if (board.isInsufficientMaterial()) {
            state.isDraw = true;
            state.winnerIndex = -1;
            state.result = "DRAW";
            state.reason = "INSUFFICIENT_MATERIAL";
        } else if (board.isRepetition(3)) {
            state.isDraw = true;
            state.winnerIndex = -1;
            state.result = "DRAW";
            state.reason = "REPETITION";
        } else if (board.getHalfMoveCounter() >= 100) {
            state.isDraw = true;
            state.winnerIndex = -1;
            state.result = "DRAW";
            state.reason = "FIFTY_MOVE";
        }

        Integer winner = state.winnerIndex >= 0 ? state.winnerIndex : null;
        return new ActionResult(state, List.of(new GameEvent(playerIndex, 0, 0, 0, state.reason, false, winner)));
    }

    private void updateStatePostMove(ChessState state, Board board, String fromStr, String toStr,
                                     String san, boolean isCapture, Piece promoPiece) {
        state.fen = board.getFen();
        state.inCheck = board.isKingAttacked();

        String promotionSymbol = null;
        if (promoPiece != null && promoPiece != Piece.NONE) {
            promotionSymbol = switch (promoPiece.getPieceType()) {
                case QUEEN -> "Q";
                case ROOK -> "R";
                case BISHOP -> "B";
                case KNIGHT -> "N";
                default -> null;
            };
        }

        state.lastMove = new GameStateResponse.LastChessMove(
                fromStr.trim().toLowerCase(),
                toStr.trim().toLowerCase(),
                san,
                isCapture,
                promotionSymbol
        );
    }

    private ActionResult handleResign(ChessState state, int playerIndex) {
        int opponent = 1 - playerIndex;
        state.winnerIndex = opponent;
        state.result = (opponent == state.whiteSlot) ? "WHITE_WINS" : "BLACK_WINS";
        state.reason = "RESIGNATION";
        state.pendingDrawOfferSlot = null;
        return new ActionResult(state, List.of(new GameEvent(playerIndex, 0, 0, 0, "RESIGNATION", false, opponent)));
    }

    private ActionResult handleOfferDraw(ChessState state, int playerIndex) {
        if (state.pendingDrawOfferSlot != null) {
            throw new IllegalArgumentException("A draw offer is already pending");
        }
        if (state.drawOffersCount[playerIndex] >= 3) {
            throw new IllegalArgumentException("Maximum draw offers reached");
        }
        state.pendingDrawOfferSlot = playerIndex;
        state.drawOffersCount[playerIndex]++;
        return new ActionResult(state, List.of(new GameEvent(playerIndex, 0, 0, 0, "OFFER_DRAW", false, null)));
    }

    private ActionResult handleAcceptDraw(ChessState state, int playerIndex) {
        if (state.pendingDrawOfferSlot == null || state.pendingDrawOfferSlot == playerIndex) {
            throw new IllegalArgumentException("No draw offer to accept");
        }
        state.isDraw = true;
        state.winnerIndex = -1;
        state.result = "DRAW";
        state.reason = "AGREEMENT";
        state.pendingDrawOfferSlot = null;
        return new ActionResult(state, List.of(new GameEvent(playerIndex, 0, 0, 0, "AGREEMENT", false, null)));
    }

    private ActionResult handleDeclineDraw(ChessState state, int playerIndex) {
        if (state.pendingDrawOfferSlot == null || state.pendingDrawOfferSlot == playerIndex) {
            throw new IllegalArgumentException("No draw offer to decline");
        }
        state.pendingDrawOfferSlot = null;
        return new ActionResult(state, List.of(new GameEvent(playerIndex, 0, 0, 0, "DECLINE_DRAW", false, null)));
    }

    public Board rebuildBoard(ChessState state) {
        Board board = new Board();
        if (state.fen != null && state.uciMoves.isEmpty()) {
            board.loadFromFen(state.fen);
            return board;
        }
        for (String uci : state.uciMoves) {
            Move m = parseUciMove(board, uci);
            board.doMove(m);
        }
        return board;
    }

    private Move parseUciMove(Board currentBoard, String uci) {
        Square f = Square.fromValue(uci.substring(0, 2).toUpperCase());
        Square t = Square.fromValue(uci.substring(2, 4).toUpperCase());
        if (uci.length() > 4) {
            String pStr = uci.substring(4, 5).toUpperCase();
            PieceType pt = switch (pStr) {
                case "Q" -> PieceType.QUEEN;
                case "R" -> PieceType.ROOK;
                case "B" -> PieceType.BISHOP;
                case "N" -> PieceType.KNIGHT;
                default -> PieceType.QUEEN;
            };
            return new Move(f, t, Piece.make(currentBoard.getSideToMove(), pt));
        }
        return new Move(f, t);
    }

    public String computeSan(ChessState state, Move nextMove) {
        try {
            if (state.uciMoves.isEmpty() && state.fen != null && !state.fen.isBlank()) {
                MoveList moveList = new MoveList(state.fen);
                moveList.add(nextMove);
                String[] sans = moveList.toSanArray();
                return sans[sans.length - 1];
            }
            Board tempBoard = new Board();
            MoveList moveList = new MoveList();
            for (String uci : state.uciMoves) {
                Move m = parseUciMove(tempBoard, uci);
                moveList.add(m);
                tempBoard.doMove(m);
            }
            moveList.add(nextMove);
            String[] sans = moveList.toSanArray();
            return sans[sans.length - 1];
        } catch (Exception e) {
            return nextMove.toString();
        }
    }

    public String serialise(ChessState state) {
        try {
            return MAPPER.writeValueAsString(state);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialise Chess state", e);
        }
    }

    public ChessState deserialise(String json) {
        try {
            return MAPPER.readValue(json, ChessState.class);
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialise Chess state", e);
        }
    }
}
