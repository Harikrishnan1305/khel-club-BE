package com.example.khel_club_master_BE.controller;

import com.example.khel_club_master_BE.dto.LeaderboardResponse;
import com.example.khel_club_master_BE.service.LeaderboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/leaderboard")
@RequiredArgsConstructor
public class LeaderboardController {

    private final LeaderboardService leaderboardService;

    @GetMapping
    public LeaderboardResponse getLeaderboard(
            @AuthenticationPrincipal Long userId,
            @RequestParam(defaultValue = "all") String scope,
            @RequestParam(defaultValue = "all") String period,
            @RequestParam(defaultValue = "all") String game,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return leaderboardService.getLeaderboard(userId, scope, period, game, limit);
    }
}
