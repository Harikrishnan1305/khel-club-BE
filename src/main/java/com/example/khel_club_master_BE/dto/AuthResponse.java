package com.example.khel_club_master_BE.dto;

public record AuthResponse(String token, UserResponse user, boolean isNewUser) {}
