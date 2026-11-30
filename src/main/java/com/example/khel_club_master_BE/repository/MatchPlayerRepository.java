package com.example.khel_club_master_BE.repository;

import com.example.khel_club_master_BE.entity.GameType;
import com.example.khel_club_master_BE.entity.MatchPlayer;
import com.example.khel_club_master_BE.entity.MatchResult;
import com.example.khel_club_master_BE.entity.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;

@Repository
public interface MatchPlayerRepository extends JpaRepository<MatchPlayer, Long> {

    // Count today's matches for daily cap
    @Query("""
        SELECT COUNT(mp) FROM MatchPlayer mp
        WHERE mp.user = :user AND mp.match.playedAt >= :from
        """)
    long countByUserSince(@Param("user") User user, @Param("from") Instant from);

    // All match-player records for a user (for stats) — eager-load match
    @EntityGraph(attributePaths = {"match"})
    List<MatchPlayer> findByUser(User user);

    // Latest N matches ordered by playedAt desc — eager-load match
    @EntityGraph(attributePaths = {"match"})
    @Query("""
        SELECT mp FROM MatchPlayer mp
        WHERE mp.user = :user
        ORDER BY mp.match.playedAt DESC
        """)
    List<MatchPlayer> findLatestByUser(@Param("user") User user, Pageable pageable);

    // For leaderboard: sum points for all users filtered by game/period
    @Query("""
        SELECT mp.user.id, SUM(mp.pointsEarned) as pts FROM MatchPlayer mp
        WHERE (:game IS NULL OR mp.match.game = :game)
          AND (:from IS NULL OR mp.match.playedAt >= :from)
        GROUP BY mp.user.id
        ORDER BY pts DESC
        """)
    List<Object[]> sumPointsByUser(
        @Param("game") GameType game,
        @Param("from") Instant from,
        Pageable pageable
    );

    // Same but limited to friend user ids
    @Query("""
        SELECT mp.user.id, SUM(mp.pointsEarned) as pts FROM MatchPlayer mp
        WHERE mp.user.id IN :userIds
          AND (:game IS NULL OR mp.match.game = :game)
          AND (:from IS NULL OR mp.match.playedAt >= :from)
        GROUP BY mp.user.id
        ORDER BY pts DESC
        """)
    List<Object[]> sumPointsByUserIn(
        @Param("userIds") List<Long> userIds,
        @Param("game") GameType game,
        @Param("from") Instant from,
        Pageable pageable
    );
}
