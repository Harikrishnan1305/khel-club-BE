package com.example.khel_club_master_BE.service;

import com.example.khel_club_master_BE.dto.LeaderboardResponse;
import com.example.khel_club_master_BE.dto.LeaderboardResponse.LeaderboardEntry;
import com.example.khel_club_master_BE.entity.GameType;
import com.example.khel_club_master_BE.entity.User;
import com.example.khel_club_master_BE.exception.AppException;
import com.example.khel_club_master_BE.repository.FriendshipRepository;
import com.example.khel_club_master_BE.repository.MatchPlayerRepository;
import com.example.khel_club_master_BE.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class LeaderboardService {

    private final UserRepository userRepository;
    private final FriendshipRepository friendshipRepository;
    private final MatchPlayerRepository matchPlayerRepository;

    @Transactional(readOnly = true)
    public LeaderboardResponse getLeaderboard(Long myId, String scope, String period, String game, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 50));

        boolean scopeFriends = "friends".equalsIgnoreCase(scope);
        boolean periodAll    = "all".equalsIgnoreCase(period);
        boolean gameAll      = "all".equalsIgnoreCase(game);

        GameType gameType = null;
        if (!gameAll) {
            try { gameType = GameType.valueOf(game.toUpperCase()); }
            catch (IllegalArgumentException e) { throw AppException.badRequest("Invalid game: " + game); }
        }

        Instant from = periodAll ? null : Instant.now().minus(7, ChronoUnit.DAYS);

        List<LeaderboardEntry> entries;

        if (periodAll && gameAll && !scopeFriends) {
            // Fast path: use User.points directly for global all-time leaderboard
            List<User> sorted = userRepository.findAll().stream()
                    .sorted(Comparator.comparingLong(User::getPoints).reversed())
                    .limit(safeLimit)
                    .toList();

            entries = new ArrayList<>();
            for (int i = 0; i < sorted.size(); i++) {
                User u = sorted.get(i);
                entries.add(new LeaderboardEntry(i + 1, u.getId(), u.getName(),
                        u.getUsername(), u.getAvatarId(), u.getPhotoUrl(), u.getPoints()));
            }
        } else {
            // Aggregate from MatchPlayer
            List<Object[]> rows;

            if (scopeFriends) {
                List<Long> relatedIds = new ArrayList<>(friendshipRepository.findRelatedUserIds(myId));
                relatedIds.add(myId);
                rows = matchPlayerRepository.sumPointsByUserIn(
                        relatedIds, gameType, from, PageRequest.of(0, safeLimit));
            } else {
                rows = matchPlayerRepository.sumPointsByUser(
                        gameType, from, PageRequest.of(0, safeLimit));
            }

            List<Long> ids = rows.stream().map(r -> (Long) r[0]).toList();
            Map<Long, User> userMap = userRepository.findAllByIds(ids).stream()
                    .collect(Collectors.toMap(User::getId, u -> u));

            entries = new ArrayList<>();
            int rank = 1;
            for (Object[] row : rows) {
                Long uid = (Long) row[0];
                long pts = ((Number) row[1]).longValue();
                User u = userMap.get(uid);
                if (u == null) { rank++; continue; }
                entries.add(new LeaderboardEntry(rank++, uid, u.getName(),
                        u.getUsername(), u.getAvatarId(), u.getPhotoUrl(), pts));
            }
        }

        // Find "me" entry
        LeaderboardEntry meEntry = entries.stream()
                .filter(e -> e.userId().equals(myId))
                .findFirst()
                .orElseGet(() -> {
                    User me = userRepository.findById(myId)
                            .orElseThrow(() -> AppException.notFound("User not found"));
                    return new LeaderboardEntry(entries.size() + 1, myId,
                            me.getName(), me.getUsername(), me.getAvatarId(), me.getPhotoUrl(), 0);
                });

        return new LeaderboardResponse(entries, meEntry);
    }
}
