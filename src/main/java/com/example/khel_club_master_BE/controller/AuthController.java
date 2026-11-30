package com.example.khel_club_master_BE.controller;

import com.example.khel_club_master_BE.dto.AuthResponse;
import com.example.khel_club_master_BE.dto.OtpSentResponse;
import com.example.khel_club_master_BE.dto.SendOtpRequest;
import com.example.khel_club_master_BE.dto.UserResponse;
import com.example.khel_club_master_BE.dto.VerifyOtpRequest;
import com.example.khel_club_master_BE.entity.User;
import com.example.khel_club_master_BE.exception.AppException;
import com.example.khel_club_master_BE.repository.UserRepository;
import com.example.khel_club_master_BE.service.JwtService;
import com.example.khel_club_master_BE.service.OtpService;
import com.example.khel_club_master_BE.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final OtpService otpService;
    private final UserService userService;
    private final JwtService jwtService;
    private final UserRepository userRepository;

    @PostMapping("/send-otp")
    public ResponseEntity<OtpSentResponse> sendOtp(@Valid @RequestBody SendOtpRequest req) {
        otpService.generateAndStore(req.phone());
        return ResponseEntity.ok(new OtpSentResponse("OTP sent successfully"));
    }

    @PostMapping("/verify-otp")
    public ResponseEntity<AuthResponse> verifyOtp(@Valid @RequestBody VerifyOtpRequest req) {
        if (!otpService.verify(req.phone(), req.code())) {
            throw AppException.badRequest("That code doesn't match");
        }

        boolean isNewUser = !userRepository.findByPhone(req.phone()).isPresent();
        User user = userService.findOrCreate(req.phone());
        String token = jwtService.generate(user.getId());

        return ResponseEntity.ok(new AuthResponse(token, UserResponse.from(user), isNewUser));
    }
}
