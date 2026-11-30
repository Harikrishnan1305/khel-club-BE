package com.example.khel_club_master_BE.controller;

import com.example.khel_club_master_BE.dto.JoinMatchmakingRequest;
import com.example.khel_club_master_BE.dto.MatchmakingStatusResponse;
import com.example.khel_club_master_BE.service.MatchmakingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/matchmaking")
@RequiredArgsConstructor
public class MatchmakingController {

    private final MatchmakingService matchmakingService;

    private Long userId(Authentication auth) {
        return (Long) auth.getPrincipal();
    }

    @PostMapping("/join")
    public ResponseEntity<MatchmakingStatusResponse> join(
            @Valid @RequestBody JoinMatchmakingRequest request,
            Authentication auth) {
        return ResponseEntity.ok(
                matchmakingService.join(userId(auth), request.game(), request.players()));
    }

    @PostMapping("/cancel")
    public ResponseEntity<MatchmakingStatusResponse> cancel(Authentication auth) {
        return ResponseEntity.ok(matchmakingService.cancel(userId(auth)));
    }

    @GetMapping("/status")
    public ResponseEntity<MatchmakingStatusResponse> status(Authentication auth) {
        return ResponseEntity.ok(matchmakingService.getStatus(userId(auth)));
    }
}
