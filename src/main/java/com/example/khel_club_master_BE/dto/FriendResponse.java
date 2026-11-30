package com.example.khel_club_master_BE.dto;

import java.time.Instant;

public record FriendResponse(
    Long id,
    String name,
    String username,
    String clubId,
    String avatarId,
    String photoUrl,
    Instant lastSeenAt
) {}
