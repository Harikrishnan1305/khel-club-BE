package com.example.khel_club_master_BE.dto;

import java.time.Instant;

public record MatchSummaryDto(
    String game,
    String mode,
    String result,
    String opponentLabel,
    String scoreText,
    Instant playedAt
) {}
