package com.example.khel_club_master_BE.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(
    name = "matches",
    indexes = {
        @Index(name = "idx_match_played_at", columnList = "played_at")
    }
)
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class Match {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private GameType game;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private MatchMode mode;

    @Builder.Default
    @Column(name = "played_at", nullable = false)
    private Instant playedAt = Instant.now();
}
