package com.example.khel_club_master_BE.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @Size(min = 1, max = 100, message = "Name must be 1-100 characters")
        String name,

        @Pattern(regexp = "^[a-zA-Z0-9_]{3,20}$",
                 message = "Username must be 3-20 characters: letters, numbers, and underscore only")
        String username,

        String avatarId,

        @Size(max = 500, message = "Photo URL too long")
        String photoUrl
) {}
