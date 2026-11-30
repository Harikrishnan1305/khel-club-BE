package com.example.khel_club_master_BE.dto;

import com.example.khel_club_master_BE.entity.GameType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record CreateRoomRequest(
    @NotNull(message = "game is required")
    GameType game,

    @NotNull(message = "maxPlayers is required")
    @Min(value = 2, message = "maxPlayers must be between 2 and 4")
    @Max(value = 4, message = "maxPlayers must be between 2 and 4")
    Integer maxPlayers
) {}
