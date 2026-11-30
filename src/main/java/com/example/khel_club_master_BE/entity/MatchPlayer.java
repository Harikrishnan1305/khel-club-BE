package com.example.khel_club_master_BE.entity;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(
    name = "match_players",
    indexes = {
        @Index(name = "idx_mp_user_played", columnList = "user_id, match_id"),
        @Index(name = "idx_mp_match", columnList = "match_id")
    }
)
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class MatchPlayer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "match_id", nullable = false)
    private Match match;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 5)
    private MatchResult result;

    @Column(nullable = false)
    private int pointsEarned;

    @Column(nullable = false)
    private int coinsEarned;

    @Column(length = 100)
    private String scoreText;

    @Column(length = 100)
    private String opponentLabel;
}
