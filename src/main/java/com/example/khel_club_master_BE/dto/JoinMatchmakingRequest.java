package com.example.khel_club_master_BE.dto;

import com.example.khel_club_master_BE.entity.GameType;
import jakarta.validation.constraints.NotNull;

public record JoinMatchmakingRequest(
        @NotNull GameType game,
        @NotNull Integer players
) {}
