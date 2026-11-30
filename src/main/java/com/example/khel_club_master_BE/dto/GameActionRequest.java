package com.example.khel_club_master_BE.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record GameActionRequest(
        @NotBlank String type,              // "ROLL" | "MOVE" | "RESIGN" | "OFFER_DRAW" | "ACCEPT_DRAW" | "DECLINE_DRAW"
        @NotNull Long expectedVersion,
        Integer tokenId,                    // for Ludo MOVE
        String from,                        // for Chess MOVE (e.g. "e2")
        String to,                          // for Chess MOVE (e.g. "e4")
        String promotion                    // for Chess MOVE (e.g. "Q", "R", "B", "N")
) {
    public GameActionRequest(String type, Long expectedVersion) {
        this(type, expectedVersion, null, null, null, null);
    }

    public GameActionRequest(String type, Long expectedVersion, Integer tokenId) {
        this(type, expectedVersion, tokenId, null, null, null);
    }
}
