package com.example.khel_club_master_BE.controller;

import com.example.khel_club_master_BE.dto.CreateRoomRequest;
import com.example.khel_club_master_BE.dto.JoinRoomRequest;
import com.example.khel_club_master_BE.dto.ReadyRequest;
import com.example.khel_club_master_BE.dto.RoomResponse;
import com.example.khel_club_master_BE.service.RoomService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/rooms")
@RequiredArgsConstructor
public class RoomController {

    private final RoomService roomService;

    private Long userId(Authentication auth) {
        return (Long) auth.getPrincipal();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RoomResponse createRoom(@Valid @RequestBody CreateRoomRequest req,
                                   Authentication auth) {
        return roomService.createRoom(userId(auth), req.game(), req.maxPlayers());
    }

    @PostMapping("/join")
    public RoomResponse joinRoom(@Valid @RequestBody JoinRoomRequest req,
                                 Authentication auth) {
        return roomService.joinRoom(userId(auth), req.code());
    }

    @GetMapping("/{code}")
    public RoomResponse getRoom(@PathVariable String code) {
        return roomService.getRoom(code);
    }

    @PostMapping("/{code}/ready")
    public RoomResponse setReady(@PathVariable String code,
                                 @Valid @RequestBody ReadyRequest req,
                                 Authentication auth) {
        return roomService.setReady(userId(auth), code, req.ready());
    }

    @PostMapping("/{code}/leave")
    public RoomResponse leaveRoom(@PathVariable String code, Authentication auth) {
        return roomService.leaveRoom(userId(auth), code);
    }

    @PostMapping("/{code}/start")
    public RoomResponse startGame(@PathVariable String code, Authentication auth) {
        return roomService.startGame(userId(auth), code);
    }
}
