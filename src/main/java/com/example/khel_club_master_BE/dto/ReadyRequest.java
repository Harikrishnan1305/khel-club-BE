package com.example.khel_club_master_BE.dto;

import jakarta.validation.constraints.NotNull;

public record ReadyRequest(
    @NotNull(message = "ready flag is required")
    Boolean ready
) {}
