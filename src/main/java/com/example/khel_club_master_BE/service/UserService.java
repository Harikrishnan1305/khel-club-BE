package com.example.khel_club_master_BE.service;

import com.example.khel_club_master_BE.entity.User;
import com.example.khel_club_master_BE.exception.AppException;
import com.example.khel_club_master_BE.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Random;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final Random random = new Random();

    public User findById(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> AppException.notFound("User not found"));
    }

    public User findOrCreate(String phone) {
        return userRepository.findByPhone(phone)
                .orElseGet(() -> createUser(phone));
    }

    @Transactional
    public User createUser(String phone) {
        String clubId = generateUniqueClubId();
        User user = User.builder()
                .phone(phone)
                .clubId(clubId)
                .build();
        return userRepository.save(user);
    }

    @Transactional
    public User updateProfile(Long userId, String name, String username, String avatarId, String photoUrl) {
        User user = findById(userId);

        // Username uniqueness check (allow same user to keep their own)
        if (username != null && !username.equalsIgnoreCase(user.getUsername())) {
            if (userRepository.existsByUsername(username)) {
                throw AppException.conflict("Username is already taken");
            }
        }

        boolean wasProfileIncomplete = !user.isProfileCompleted();

        if (name != null) user.setName(name);
        if (username != null) user.setUsername(username);
        if (avatarId != null) user.setAvatarId(avatarId);
        if (photoUrl != null) user.setPhotoUrl(photoUrl);

        // Mark profile complete when name + username are both set
        if (user.getName() != null && !user.getName().isBlank()
                && user.getUsername() != null && !user.getUsername().isBlank()) {
            if (wasProfileIncomplete) {
                user.setProfileCompleted(true);
                user.setCoins(user.getCoins() + 500);
            }
        }

        return userRepository.save(user);
    }

    public boolean isUsernameAvailable(String username) {
        return !userRepository.existsByUsername(username);
    }

    private String generateUniqueClubId() {
        for (int attempt = 0; attempt < 20; attempt++) {
            String id = "KC" + String.format("%04d", random.nextInt(10000));
            if (!userRepository.existsByClubId(id)) {
                return id;
            }
        }
        throw new IllegalStateException("Could not generate unique club ID after 20 attempts");
    }
}
