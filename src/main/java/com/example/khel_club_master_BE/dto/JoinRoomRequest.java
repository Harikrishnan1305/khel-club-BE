package com.example.khel_club_master_BE.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record JoinRoomRequest(
    @NotBlank(message = "code is required")
    @Size(min = 6, max = 6, message = "code must be 6 characters")
    String code
) {}
