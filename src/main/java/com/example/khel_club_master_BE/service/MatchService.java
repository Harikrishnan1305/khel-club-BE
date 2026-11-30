package com.example.khel_club_master_BE.service;

import com.example.khel_club_master_BE.dto.MatchSummaryDto;
import com.example.khel_club_master_BE.dto.ReportMatchRequest;
import com.example.khel_club_master_BE.dto.ReportMatchResponse;
import com.example.khel_club_master_BE.dto.StatsResponse;
import com.example.khel_club_master_BE.dto.UserResponse;
import com.example.khel_club_master_BE.entity.*;
import com.example.khel_club_master_BE.exception.AppException;
import com.example.khel_club_master_BE.repository.MatchPlayerRepository;
import com.example.khel_club_master_BE.repository.MatchRepository;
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
public class MatchService {

    private final MatchRepository matchRepository;
    private final MatchPlayerRepository matchPlayerRepository;
    private final UserRepository userRepository;

    // Reward table: WON → [points, coins], LOST → [10, 0]
    private static final Map<GameType, int[]> WIN_REWARDS = Map.of(
            GameType.SNAKES, new int[]{50, 20},
            GameType.LUDO,   new int[]{60, 25},
            GameType.CHESS,  new int[]{70, 30},
            GameType.CARROM, new int[]{70, 30}
    );
    private static final int DAILY_CAP = 30;

    private User requireUser(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> AppException.notFound("User not found"));
    }

    @Transactional
    public ReportMatchResponse reportMatch(Long userId, ReportMatchRequest req) {
        User user = requireUser(userId);

        // Daily cap check
        Instant todayStart = Instant.now().truncatedTo(ChronoUnit.DAYS);
        long todayCount = matchPlayerRepository.countByUserSince(user, todayStart);
        if (todayCount >= DAILY_CAP) {
            throw AppException.badRequest("Daily match limit reached (max " + DAILY_CAP + ").");
        }

        // Create match
        Match match = matchRepository.save(Match.builder()
                .game(req.game())
                .mode(req.mode())
                .playedAt(Instant.now())
                .build());

        // Compute rewards
        int points, coins;
        if (req.result() == MatchResult.WON) {
            int[] rewards = WIN_REWARDS.get(req.game());
            points = rewards[0];
            coins  = rewards[1];
        } else if (req.result() == MatchResult.DRAW) {
            points = 30;
            coins  = 10;
        } else {
            points = 10;
            coins  = 0;
        }

        // Create match player
        matchPlayerRepository.save(MatchPlayer.builder()
                .match(match)
                .user(user)
                .result(req.result())
                .pointsEarned(points)
                .coinsEarned(coins)
                .scoreText(req.scoreText())
                .opponentLabel(req.opponentLabel())
                .build());

        // Update user totals
        user.setPoints(user.getPoints() + points);
        user.setCoins(user.getCoins() + coins);
        userRepository.save(user);

        return new ReportMatchResponse(UserResponse.from(user), points, coins);
    }

    @Transactional(readOnly = true)
    public StatsResponse getStats(Long userId) {
        User user = requireUser(userId);
        List<MatchPlayer> all = matchPlayerRepository.findByUser(user);

        int played = all.size();
        int wins = (int) all.stream().filter(mp -> mp.getResult() == MatchResult.WON).count();
        int winRate = played == 0 ? 0 : (wins * 100 / played);

        // Per-game breakdown
        Map<GameType, List<MatchPlayer>> byGame = all.stream()
                .collect(Collectors.groupingBy(mp -> mp.getMatch().getGame()));

        List<StatsResponse.GameStats> perGame = Arrays.stream(GameType.values())
                .filter(byGame::containsKey)
                .map(g -> {
                    List<MatchPlayer> gList = byGame.get(g);
                    int gPlayed = gList.size();
                    int gWins = (int) gList.stream().filter(mp -> mp.getResult() == MatchResult.WON).count();
                    int gRate = gPlayed == 0 ? 0 : (gWins * 100 / gPlayed);
                    return new StatsResponse.GameStats(g.name(), gPlayed, gWins, gRate);
                })
                .toList();

        return new StatsResponse(played, wins, winRate, perGame);
    }

    @Transactional(readOnly = true)
    public List<MatchSummaryDto> getLatestMatches(Long userId, int limit) {
        User user = requireUser(userId);
        int safeLimit = Math.max(1, Math.min(limit, 50));
        return matchPlayerRepository.findLatestByUser(user, PageRequest.of(0, safeLimit))
                .stream()
                .map(mp -> new MatchSummaryDto(
                        mp.getMatch().getGame().name(),
                        mp.getMatch().getMode().name(),
                        mp.getResult().name(),
                        mp.getOpponentLabel(),
                        mp.getScoreText(),
                        mp.getMatch().getPlayedAt()
                ))
                .toList();
    }
}
