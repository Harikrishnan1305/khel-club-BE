package com.example.khel_club_master_BE.controller;

import com.example.khel_club_master_BE.dto.*;
import com.example.khel_club_master_BE.service.FriendService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/friends")
@RequiredArgsConstructor
public class FriendController {

    private final FriendService friendService;

    @GetMapping
    public List<FriendResponse> getFriends(@AuthenticationPrincipal Long userId) {
        return friendService.getFriends(userId);
    }

    @GetMapping("/search")
    public List<UserResponse> search(@AuthenticationPrincipal Long userId,
                                     @RequestParam String q) {
        return friendService.searchUsers(userId, q);
    }

    @PostMapping("/requests")
    public ResponseEntity<Void> sendRequest(@AuthenticationPrincipal Long userId,
                                            @Valid @RequestBody SendFriendRequestRequest req) {
        friendService.sendRequest(userId, req.clubId());
        return ResponseEntity.ok().build();
    }

    @GetMapping("/requests")
    public List<FriendRequestResponse> getIncomingRequests(@AuthenticationPrincipal Long userId) {
        return friendService.getIncomingRequests(userId);
    }

    @PostMapping("/requests/{id}/accept")
    public ResponseEntity<Void> acceptRequest(@AuthenticationPrincipal Long userId,
                                              @PathVariable Long id) {
        friendService.acceptRequest(userId, id);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/requests/{id}/decline")
    public ResponseEntity<Void> declineRequest(@AuthenticationPrincipal Long userId,
                                               @PathVariable Long id) {
        friendService.declineRequest(userId, id);
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/{friendUserId}")
    public ResponseEntity<Void> removeFriend(@AuthenticationPrincipal Long userId,
                                             @PathVariable Long friendUserId) {
        friendService.removeFriend(userId, friendUserId);
        return ResponseEntity.ok().build();
    }
}
