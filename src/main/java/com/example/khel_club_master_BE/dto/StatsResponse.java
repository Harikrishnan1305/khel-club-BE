package com.example.khel_club_master_BE.dto;

import java.util.List;

public record StatsResponse(
    int played,
    int wins,
    int winRatePercent,
    List<GameStats> perGame
) {
    public record GameStats(
        String game,
        int played,
        int wins,
        int winRatePercent
    ) {}
}
