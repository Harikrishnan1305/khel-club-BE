package com.example.khel_club_master_BE.repository;

import com.example.khel_club_master_BE.entity.GameSession;
import com.example.khel_club_master_BE.entity.GameSessionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface GameSessionRepository extends JpaRepository<GameSession, Long> {

    Optional<GameSession> findByRoomCode(String roomCode);

    /** Find all active sessions for a given game. */
    List<GameSession> findByGameAndStatus(com.example.khel_club_master_BE.entity.GameType game, GameSessionStatus status);

    /** Find all active sessions with an expired turn deadline (for the scheduler). */
    List<GameSession> findByStatusAndTurnDeadlineBefore(GameSessionStatus status, Instant deadline);
}
