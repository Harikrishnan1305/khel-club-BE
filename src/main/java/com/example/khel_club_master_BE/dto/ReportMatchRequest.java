package com.example.khel_club_master_BE.dto;

import com.example.khel_club_master_BE.entity.GameType;
import com.example.khel_club_master_BE.entity.MatchMode;
import com.example.khel_club_master_BE.entity.MatchResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ReportMatchRequest(
    @NotNull GameType game,
    @NotNull MatchMode mode,
    @NotNull MatchResult result,
    @NotBlank String opponentLabel,
    String scoreText
) {}
