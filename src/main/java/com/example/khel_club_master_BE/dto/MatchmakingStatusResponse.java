package com.example.khel_club_master_BE.dto;

public record MatchmakingStatusResponse(
        String state,          // IDLE | SEARCHING | MATCHED | TIMED_OUT
        long elapsedSeconds,
        String roomCode        // non-null only when MATCHED
) {}
