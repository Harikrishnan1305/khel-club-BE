package com.example.khel_club_master_BE.dto;

import java.time.Instant;

public record FriendRequestResponse(
    Long requestId,
    Long requesterId,
    String requesterName,
    String requesterUsername,
    String requesterClubId,
    String requesterAvatarId,
    Instant createdAt
) {}
