package com.example.khel_club_master_BE.controller;

import com.example.khel_club_master_BE.dto.GameActionRequest;
import com.example.khel_club_master_BE.dto.GameStateResponse;
import com.example.khel_club_master_BE.service.GameSessionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/games")
@RequiredArgsConstructor
public class GameController {

    private final GameSessionService gameSessionService;

    private Long userId(Authentication auth) {
        return (Long) auth.getPrincipal();
    }

    /** Returns the current game state. Only room members may call this. */
    @GetMapping("/{code}")
    public GameStateResponse getState(@PathVariable String code, Authentication auth) {
        return gameSessionService.getState(userId(auth), code);
    }

    /**
     * Submits an action (currently only ROLL).
     * Returns 409 if expectedVersion is stale.
     * Returns 400 "Not your turn" if the caller is not the current player.
     */
    @PostMapping("/{code}/actions")
    public GameStateResponse action(@PathVariable String code,
                                    @Valid @RequestBody GameActionRequest req,
                                    Authentication auth) {
        return gameSessionService.handleAction(userId(auth), code, req);
    }
}
