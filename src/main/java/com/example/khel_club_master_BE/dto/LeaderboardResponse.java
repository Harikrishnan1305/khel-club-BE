package com.example.khel_club_master_BE.dto;

import java.util.List;

public record LeaderboardResponse(
    List<LeaderboardEntry> entries,
    LeaderboardEntry me
) {
    public record LeaderboardEntry(
        int rank,
        Long userId,
        String name,
        String username,
        String avatarId,
        String photoUrl,
        long points
    ) {}
}
