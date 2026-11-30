package com.example.khel_club_master_BE.dto;

import com.example.khel_club_master_BE.entity.GameType;
import com.example.khel_club_master_BE.entity.RoomStatus;

import java.time.Instant;
import java.util.List;

public record RoomResponse(
    Long id,
    String code,
    GameType game,
    int maxPlayers,
    Long hostUserId,
    RoomStatus status,
    Instant createdAt,
    Instant lastActivityAt,
    List<RoomPlayerResponse> players
) {
    public record RoomPlayerResponse(
        Long userId,
        String name,
        String username,
        String avatarId,
        String photoUrl,
        int slot,
        String team,
        boolean ready,
        boolean isHost
    ) {}
}
