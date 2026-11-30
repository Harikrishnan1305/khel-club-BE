package com.example.khel_club_master_BE.service;

import com.example.khel_club_master_BE.dto.FriendRequestResponse;
import com.example.khel_club_master_BE.dto.FriendResponse;
import com.example.khel_club_master_BE.dto.UserResponse;
import com.example.khel_club_master_BE.entity.Friendship;
import com.example.khel_club_master_BE.entity.FriendshipStatus;
import com.example.khel_club_master_BE.entity.User;
import com.example.khel_club_master_BE.exception.AppException;
import com.example.khel_club_master_BE.repository.FriendshipRepository;
import com.example.khel_club_master_BE.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class FriendService {

    private final FriendshipRepository friendshipRepository;
    private final UserRepository userRepository;

    // ── Helpers ──────────────────────────────────────────────────────────────

    private User requireUser(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> AppException.notFound("User not found"));
    }

    private FriendResponse toFriendResponse(User u) {
        return new FriendResponse(
                u.getId(), u.getName(), u.getUsername(),
                u.getClubId(), u.getAvatarId(), u.getPhotoUrl(), u.getLastSeenAt()
        );
    }

    private User friendOf(Friendship f, Long myId) {
        return f.getRequester().getId().equals(myId) ? f.getAddressee() : f.getRequester();
    }

    // ── Endpoints ─────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<FriendResponse> getFriends(Long userId) {
        return friendshipRepository.findAcceptedFriends(userId).stream()
                .map(f -> toFriendResponse(friendOf(f, userId)))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<UserResponse> searchUsers(Long myId, String q) {
        if (q == null || q.isBlank()) return List.of();

        List<Long> excluded = friendshipRepository.findRelatedUserIds(myId);
        excluded = new java.util.ArrayList<>(excluded);
        excluded.add(myId);

        String pattern = "%" + q.toLowerCase() + "%";
        List<Long> finalExcluded = excluded;

        // Query users whose name, username, or clubId matches, excluding self + related
        List<User> results = userRepository.findAll().stream()
                .filter(u -> !finalExcluded.contains(u.getId()))
                .filter(u -> (u.getName() != null && u.getName().toLowerCase().contains(q.toLowerCase()))
                        || (u.getUsername() != null && u.getUsername().toLowerCase().contains(q.toLowerCase()))
                        || (u.getClubId() != null && u.getClubId().toLowerCase().contains(q.toLowerCase())))
                .limit(20)
                .toList();

        return results.stream().map(UserResponse::from).toList();
    }

    @Transactional
    public void sendRequest(Long requesterId, String targetClubId) {
        User requester = requireUser(requesterId);
        User addressee = userRepository.findAll().stream()
                .filter(u -> targetClubId.equalsIgnoreCase(u.getClubId()))
                .findFirst()
                .orElseThrow(() -> AppException.notFound("No user found with club ID: " + targetClubId));

        if (requester.getId().equals(addressee.getId())) {
            throw AppException.badRequest("You cannot send a friend request to yourself.");
        }

        Optional<Friendship> existing = friendshipRepository.findBetween(requesterId, addressee.getId());
        if (existing.isPresent()) {
            Friendship f = existing.get();
            if (f.getStatus() == FriendshipStatus.ACCEPTED) {
                throw AppException.conflict("You are already friends.");
            }
            throw AppException.conflict("A friend request already exists.");
        }

        Friendship friendship = Friendship.builder()
                .requester(requester)
                .addressee(addressee)
                .status(FriendshipStatus.PENDING)
                .build();
        friendshipRepository.save(friendship);
    }

    @Transactional(readOnly = true)
    public List<FriendRequestResponse> getIncomingRequests(Long userId) {
        User me = requireUser(userId);
        return friendshipRepository.findByAddresseeAndStatus(me, FriendshipStatus.PENDING)
                .stream()
                .map(f -> {
                    User r = f.getRequester();
                    return new FriendRequestResponse(
                            f.getId(), r.getId(), r.getName(),
                            r.getUsername(), r.getClubId(), r.getAvatarId(), f.getCreatedAt()
                    );
                })
                .toList();
    }

    @Transactional
    public void acceptRequest(Long userId, Long requestId) {
        Friendship f = friendshipRepository.findById(requestId)
                .orElseThrow(() -> AppException.notFound("Friend request not found"));
        if (!f.getAddressee().getId().equals(userId)) {
            throw AppException.badRequest("Not your request to accept");
        }
        if (f.getStatus() != FriendshipStatus.PENDING) {
            throw AppException.badRequest("Request is not pending");
        }
        f.setStatus(FriendshipStatus.ACCEPTED);
        friendshipRepository.save(f);
    }

    @Transactional
    public void declineRequest(Long userId, Long requestId) {
        Friendship f = friendshipRepository.findById(requestId)
                .orElseThrow(() -> AppException.notFound("Friend request not found"));
        if (!f.getAddressee().getId().equals(userId)) {
            throw AppException.badRequest("Not your request to decline");
        }
        friendshipRepository.delete(f);
    }

    @Transactional
    public void removeFriend(Long userId, Long friendUserId) {
        Friendship f = friendshipRepository.findBetween(userId, friendUserId)
                .orElseThrow(() -> AppException.notFound("Friendship not found"));
        friendshipRepository.delete(f);
    }
}
