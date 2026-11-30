package com.example.khel_club_master_BE.repository;

import com.example.khel_club_master_BE.entity.Friendship;
import com.example.khel_club_master_BE.entity.FriendshipStatus;
import com.example.khel_club_master_BE.entity.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface FriendshipRepository extends JpaRepository<Friendship, Long> {

    // Any relation between two users (either direction)
    @EntityGraph(attributePaths = {"requester", "addressee"})
    @Query("""
        SELECT f FROM Friendship f
        WHERE (f.requester.id = :a AND f.addressee.id = :b)
           OR (f.requester.id = :b AND f.addressee.id = :a)
        """)
    Optional<Friendship> findBetween(@Param("a") Long a, @Param("b") Long b);

    // All accepted friends for a user (eager-load both sides)
    @EntityGraph(attributePaths = {"requester", "addressee"})
    @Query("""
        SELECT f FROM Friendship f
        WHERE f.status = 'ACCEPTED'
          AND (f.requester.id = :userId OR f.addressee.id = :userId)
        """)
    List<Friendship> findAcceptedFriends(@Param("userId") Long userId);

    // Incoming pending requests (I am the addressee) — eager-load requester
    @EntityGraph(attributePaths = {"requester"})
    List<Friendship> findByAddresseeAndStatus(User addressee, FriendshipStatus status);

    // IDs of all users already related (any direction, any status)
    @Query("""
        SELECT CASE WHEN f.requester.id = :userId THEN f.addressee.id ELSE f.requester.id END
        FROM Friendship f
        WHERE f.requester.id = :userId OR f.addressee.id = :userId
        """)
    List<Long> findRelatedUserIds(@Param("userId") Long userId);
}
