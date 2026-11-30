package com.example.khel_club_master_BE.dto;

public record ReportMatchResponse(
    UserResponse user,
    int pointsEarned,
    int coinsEarned
) {}
