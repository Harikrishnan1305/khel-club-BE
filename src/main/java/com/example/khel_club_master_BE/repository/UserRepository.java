package com.example.khel_club_master_BE.repository;

import com.example.khel_club_master_BE.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByPhone(String phone);
    Optional<User> findByUsername(String username);
    boolean existsByUsername(String username);
    boolean existsByClubId(String clubId);

    @Modifying
    @Transactional
    @Query("UPDATE User u SET u.lastSeenAt = :ts WHERE u.id = :id")
    void updateLastSeenAt(@Param("id") Long id, @Param("ts") Instant ts);

    @Query("SELECT u FROM User u WHERE u.id IN :ids")
    List<User> findAllByIds(@Param("ids") List<Long> ids);
}
