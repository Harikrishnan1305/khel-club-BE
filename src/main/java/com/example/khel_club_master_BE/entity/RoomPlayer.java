package com.example.khel_club_master_BE.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(
    name = "room_players",
    uniqueConstraints = @UniqueConstraint(columnNames = {"room_id", "user_id"})
)
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class RoomPlayer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "room_id", nullable = false)
    private Room room;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** 0-indexed seat number */
    @Column(nullable = false)
    private int slot;

    /**
     * Team assignment: slots 0,2 → "A", slots 1,3 → "B"
     * null for 2-player games.
     */
    @Column(length = 1)
    private String team;

    @Builder.Default
    @Column(nullable = false)
    private boolean ready = false;

    @Builder.Default
    @Column(nullable = false, updatable = false)
    private Instant joinedAt = Instant.now();
}
