package com.example.khel_club_master_BE.controller;

import com.example.khel_club_master_BE.dto.UpdateProfileRequest;
import com.example.khel_club_master_BE.dto.UserResponse;
import com.example.khel_club_master_BE.dto.UsernameAvailableResponse;
import com.example.khel_club_master_BE.entity.User;
import com.example.khel_club_master_BE.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @GetMapping("/me")
    public ResponseEntity<UserResponse> getMe(@AuthenticationPrincipal Long userId) {
        User user = userService.findById(userId);
        return ResponseEntity.ok(UserResponse.from(user));
    }

    @PutMapping("/me")
    public ResponseEntity<UserResponse> updateMe(
            @AuthenticationPrincipal Long userId,
            @Valid @RequestBody UpdateProfileRequest req) {
        User updated = userService.updateProfile(userId, req.name(), req.username(), req.avatarId(), req.photoUrl());
        return ResponseEntity.ok(UserResponse.from(updated));
    }

    @GetMapping("/username-available")
    public ResponseEntity<UsernameAvailableResponse> usernameAvailable(
            @RequestParam String username) {
        boolean available = userService.isUsernameAvailable(username);
        return ResponseEntity.ok(new UsernameAvailableResponse(username, available));
    }
}
