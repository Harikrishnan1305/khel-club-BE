package com.example.khel_club_master_BE.repository;

import com.example.khel_club_master_BE.entity.Room;
import com.example.khel_club_master_BE.entity.RoomPlayer;
import com.example.khel_club_master_BE.entity.RoomStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface RoomPlayerRepository extends JpaRepository<RoomPlayer, Long> {

    @EntityGraph(attributePaths = {"user"})
    List<RoomPlayer> findByRoomOrderBySlotAsc(Room room);

    Optional<RoomPlayer> findByRoomAndUserId(Room room, Long userId);

    /** Find the active (non-closed) room a user is currently in */
    @Query("""
        SELECT rp FROM RoomPlayer rp
        JOIN rp.room r
        WHERE rp.user.id = :userId
          AND r.status <> com.example.khel_club_master_BE.entity.RoomStatus.CLOSED
        ORDER BY rp.joinedAt DESC
        """)
    @Transactional(readOnly = true)
    List<RoomPlayer> findActiveRoomMemberships(Long userId);

    int countByRoom(Room room);

    boolean existsByRoomAndUserId(Room room, Long userId);
}
