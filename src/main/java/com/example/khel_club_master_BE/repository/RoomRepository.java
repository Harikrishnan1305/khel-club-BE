package com.example.khel_club_master_BE.repository;

import com.example.khel_club_master_BE.entity.Room;
import com.example.khel_club_master_BE.entity.RoomStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RoomRepository extends JpaRepository<Room, Long> {

    Optional<Room> findByCode(String code);

    boolean existsByCode(String code);

    /** Rooms where this user is the host and not closed, used for host-leave logic */
    List<Room> findByHostUserIdAndStatusNot(Long hostUserId, RoomStatus status);

    /** Close all rooms inactive for more than the given cutoff */
    @Modifying
    @Transactional
    @Query("UPDATE Room r SET r.status = 'CLOSED' WHERE r.status = 'WAITING' AND r.lastActivityAt < :cutoff")
    int closeInactiveRooms(Instant cutoff);
}
