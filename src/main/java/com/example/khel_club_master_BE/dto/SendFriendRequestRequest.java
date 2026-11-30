package com.example.khel_club_master_BE.dto;

import jakarta.validation.constraints.NotBlank;

public record SendFriendRequestRequest(
    @NotBlank String clubId
) {}
