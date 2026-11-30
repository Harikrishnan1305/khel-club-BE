package com.example.khel_club_master_BE.dto;

import com.example.khel_club_master_BE.entity.User;

import java.time.Instant;

public record UserResponse(
        Long id,
        String phone,
        String name,
        String username,
        String clubId,
        String avatarId,
        String photoUrl,
        long coins,
        long points,
        boolean profileCompleted,
        Instant createdAt,
        Instant lastSeenAt
) {
    public static UserResponse from(User u) {
        return new UserResponse(
                u.getId(), u.getPhone(), u.getName(), u.getUsername(),
                u.getClubId(), u.getAvatarId(), u.getPhotoUrl(),
                u.getCoins(), u.getPoints(), u.isProfileCompleted(),
                u.getCreatedAt(), u.getLastSeenAt()
        );
    }
}
