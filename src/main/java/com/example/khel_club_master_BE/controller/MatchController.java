package com.example.khel_club_master_BE.controller;

import com.example.khel_club_master_BE.dto.*;
import com.example.khel_club_master_BE.service.MatchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class MatchController {

    private final MatchService matchService;

    @PostMapping("/api/matches/report")
    public ReportMatchResponse reportMatch(@AuthenticationPrincipal Long userId,
                                           @Valid @RequestBody ReportMatchRequest req) {
        return matchService.reportMatch(userId, req);
    }

    @GetMapping("/api/users/me/stats")
    public StatsResponse getStats(@AuthenticationPrincipal Long userId) {
        return matchService.getStats(userId);
    }

    @GetMapping("/api/users/me/matches")
    public List<MatchSummaryDto> getMatches(@AuthenticationPrincipal Long userId,
                                            @RequestParam(defaultValue = "10") int limit) {
        return matchService.getLatestMatches(userId, limit);
    }
}
