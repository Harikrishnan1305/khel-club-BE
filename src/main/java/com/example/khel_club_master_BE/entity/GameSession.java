package com.example.khel_club_master_BE.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * Persists the authoritative state of an active or finished online game.
 * One session per room; created when the room status flips to STARTED.
 */
@Entity
@Table(name = "game_sessions",
       indexes = @Index(name = "idx_gs_room_code", columnList = "room_code", unique = true))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class GameSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Matches Room.code — 1:1 relationship without a foreign key dependency. */
    @Column(name = "room_code", unique = true, nullable = false, length = 6)
    private String roomCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private GameType game;

    @Enumerated(EnumType.STRING)
    @Builder.Default
    @Column(nullable = false, length = 10)
    private GameSessionStatus status = GameSessionStatus.ACTIVE;

    /**
     * Monotonically increasing counter; bumped on every state change.
     * Clients send expectedVersion to detect and reject stale actions (409 Conflict).
     */
    @Builder.Default
    @Column(nullable = false)
    private long version = 0;

    /**
     * JSON-serialised game-specific state (positions, etc.).
     * Stored as a TEXT column; parsed by the engine on every action.
     */
    @Column(name = "state_json", nullable = false, columnDefinition = "TEXT")
    private String stateJson;

    /** Index into the ordered players list of whose turn it currently is. */
    @Builder.Default
    @Column(nullable = false)
    private int currentPlayerIndex = 0;

    /** Wall-clock deadline for the current player's move; null only before first action. */
    @Column
    private Instant turnDeadline;

    @Builder.Default
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Builder.Default
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    @PreUpdate
    public void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
