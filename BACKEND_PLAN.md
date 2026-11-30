# Khel Club — Backend Plan

Spring Boot backend for Khel Club (Carrom, Chess, Snakes & Ladders, Ludo) supporting React Native frontend.

## Phases
| Phase | Status | Summary |
|-------|--------|---------|
| B1 | ✅ Done | Setup, health endpoint, dev H2 profile, CORS, 0.0.0.0 |
| B2 | ✅ Done | Phone auth, OTP, JWT, User entity, profile management |
| B3 | ✅ Done | Friends, match reporting, stats, leaderboard |
| B4 | ✅ Done | Private rooms, host handover, one-room-per-user, STOMP broadcast |
| B5 | ✅ Done | Online matchmaking (in-memory queue), skill window, STOMP push |
| B6a | ✅ Done | Server-authoritative online Snakes & Ladders (GameSession, SnakesEngine, turn timer, forfeit, rewards) |
| B6b | ✅ Done | Server-authoritative online Ludo (LudoEngine, blocks, captures, SELECT phase, AFK auto-pick) |
| B6c | ✅ Done | Server-authoritative online Chess (chesslib, clocks, draw offers, checkmate, DRAW rewards) |

## Architecture & Rules
- **Base Path**: All REST endpoints prefixed with `/api`
- **DTOs**: Dedicated request/response DTOs for every endpoint; JPA entities never exposed
- **Security**: Stateless JWT filter; public endpoints explicitly whitelisted; 401 JSON on missing/bad token
- **Validation**: Jakarta Bean Validation (`@Valid`) on all request bodies
- **Error Handling**: Single `@RestControllerAdvice` → `{message, fieldErrors}` consistently
- **Configuration**: `application.yml` with `dev` (H2), `mysql`, `prod` profiles; no secrets in Git
- **Dev OTP**: Fixed code `482619` when `app.otp.dev-mode: true`; random 6-digit + TODO log when false
- **Rewards**: Server decides all reward amounts; client only reports result + game
- **Matchmaking**: In-memory single-server queue per (game, playerCount); thread-safe via ReentrantLock. (For horizontal multi-server scaling, back with Redis sorted sets in production).

## Core Data Models
- **User**: `id, phone, name, username, clubId, avatarId, photoUrl, coins(0), points(0), profileCompleted, lastSeenAt, createdAt`
- **Friendship**: `id, requester→User, addressee→User, status(PENDING|ACCEPTED), createdAt`
- **Match**: `id, game(CARROM|CHESS|SNAKES|LUDO), mode(BOTS|FRIENDS|ONLINE), playedAt`
- **MatchPlayer**: `id, match, user, result(WON|LOST), pointsEarned, coinsEarned, scoreText, opponentLabel`
- **Room**: `id, code(6-char unique A-Z2-9), game, maxPlayers, hostUser, status(WAITING|STARTED|CLOSED), createdAt, lastActivityAt`
- **RoomPlayer**: `id, room, user, slot(0-indexed), team(A/B for 4p), ready, joinedAt` — unique(room,user)

## Endpoint Table (B1–B5)

### B1 — Health
| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/health` | Public | Returns `{"status":"ok"}` |

### B2 — Auth & Users
| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/auth/send-otp` | Public | Send OTP to phone (Indian 10-digit). Rate-limited 5/10min |
| POST | `/api/auth/verify-otp` | Public | Verify OTP → `{token, user, isNewUser}` |
| GET | `/api/users/me` | JWT | Current user profile |
| PUT | `/api/users/me` | JWT | Update name/username/avatarId/photoUrl. First save → +500 coins |
| GET | `/api/users/username-available?username=` | Public | `{available: bool}` |

### B3 — Friends, Matches, Leaderboard
| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/friends` | JWT | List accepted friends with lastSeenAt |
| GET | `/api/friends/search?q=` | JWT | Search users by name/username/clubId (max 20, excludes self + friends) |
| POST | `/api/friends/requests` | JWT | Send request by `{clubId}` |
| GET | `/api/friends/requests` | JWT | Incoming pending requests |
| POST | `/api/friends/requests/{id}/accept` | JWT | Accept a request |
| POST | `/api/friends/requests/{id}/decline` | JWT | Decline (delete) a request |
| DELETE | `/api/friends/{userId}` | JWT | Remove a friendship |
| POST | `/api/matches/report` | JWT | Report match result; server computes rewards |
| GET | `/api/users/me/stats` | JWT | `{played, wins, winRatePercent, perGame[]}` |
| GET | `/api/users/me/matches?limit=10` | JWT | Latest matches |
| GET | `/api/leaderboard` | JWT | `?scope=all\|friends&period=all\|week&game=all\|CARROM\|CHESS\|SNAKES\|LUDO&limit=50` |

### B4 — Private Rooms + WebSocket
| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/rooms` | JWT | Create room `{game, maxPlayers}`. Host auto-joins slot 0, ready=true |
| POST | `/api/rooms/join` | JWT | Join by `{code}`. Errors: "Room not found", "Room is full", "Game already started" |
| GET | `/api/rooms/{code}` | JWT | Full room state with players |
| POST | `/api/rooms/{code}/ready` | JWT | Set `{ready: bool}` |
| POST | `/api/rooms/{code}/leave` | JWT | Leave; host handover to next slot; close if empty |
| POST | `/api/rooms/{code}/start` | JWT | Host only; needs ≥2 players all ready |

**STOMP WebSocket (Rooms):**
- Endpoint: `ws://host/ws` (SockJS fallback available)
- Auth: JWT in CONNECT frame header `Authorization: Bearer <token>` (or `token`)
- Subscribe: `/topic/rooms/{code}` — only room members may subscribe
- Broadcast: Full `RoomResponse` JSON on every room state change
- Inactive cleanup: WAITING rooms with no activity for 2h closed every 30min

### B5 — Matchmaking + WebSocket
| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/matchmaking/join` | JWT | Join queue `{game, players}`. Errors: "Leave your current room first", invalid players |
| POST | `/api/matchmaking/cancel` | JWT | Cancel searching → `{state: "IDLE"}` |
| GET | `/api/matchmaking/status` | JWT | Get status `{state: IDLE\|SEARCHING\|MATCHED\|TIMED_OUT, elapsedSeconds, roomCode}` |

**STOMP User Destination (Matchmaking):**
- Subscribe: `/user/queue/matchmaking` (authenticated session)
- Push payload: `{state: "MATCHED"|"TIMED_OUT", elapsedSeconds, roomCode}`
- Matching window: ±300 points initially, +200 every 5s, open after 20s
- Timeout: 45 seconds (evicts and pushes TIMED_OUT). Inactivity eviction if stale > 30s.

## Reward Table (B3)
| Game | WON: Points | WON: Coins | LOST: Points | LOST: Coins |
|------|-------------|------------|--------------|-------------|
| CARROM | 70 | 30 | 10 | 0 |
| CHESS | 70 | 30 | 10 | 0 |
| SNAKES | 50 | 20 | 10 | 0 |
| LUDO | 60 | 25 | 10 | 0 |

Daily cap: 30 matches/user/day.

## B6 — Game Session Design (reusable for all games)

### GameSession entity
- `id, roomCode (unique FK), game, status (ACTIVE|FINISHED), version (long, optimistic),`
  `stateJson (TEXT — serialised game state), currentPlayerIndex, turnDeadline, createdAt, updatedAt`
- Created automatically when a room transitions to STARTED (both RoomService.startGame and MatchmakingService.formMatch call GameSessionService.createSession).
- A per-session `ReentrantLock` (held in-memory, keyed by roomCode) ensures concurrent actions are serialised without full-table locking.

### GameEngine interface (pure Java, no Spring)
```java
interface GameEngine {
    Object initialState(List<SessionPlayer> players);           // → game-specific POJO
    ActionResult applyAction(Object state, int playerIndex, Map<String,Object> action);
}
record ActionResult(Object newState, List<GameEvent> events) {}
record GameEvent(int playerIndex, int roll, int from, int to,
                 String via, boolean extraTurn, Integer winner) {}
```
Ludo and Chess engines implement the same interface.

### SnakesEngine rules
Board 1-100, server rolls dice with SecureRandom.
- Ladders: 3→22, 8→30, 28→55, 58→77
- Snakes: 52→31, 65→44, 97→74
- Exact roll needed to reach 100; overshoot = stay.
- Landing on a ladder bottom → top; snake head → tail.
- Rolling 6 gives an extra turn (currentPlayerIndex unchanged).
- First to reach 100 wins.

### B6a — Online Snakes & Ladders REST + WebSocket
| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/games/{code}` | JWT + room member | Full session state |
| POST | `/api/games/{code}/actions` | JWT + room member | `{type:"ROLL", expectedVersion}` |

Errors: 409 stale version, 400 "Not your turn", 400 "Game not active".

**STOMP:** broadcast same `GameStateResponse` to `/topic/games/{code}` after every change.
Channel interceptor extended: `/topic/games/**` requires room membership.

### B6b — Online Ludo REST + WebSocket
Reuses the GameSession entity, GameEngine interface, STOMP topic `/topic/games/{code}`, turn timer, forfeit, and match recording.

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/games/{code}` | JWT + room member | Full session state + `ludoState` |
| POST | `/api/games/{code}/actions` | JWT + room member | `{type:"ROLL", expectedVersion}` or `{type:"MOVE", tokenId:0..3, expectedVersion}` |

**Rules & State:**
- 4 tokens per player, progress 0..57 (0 = yard, 1..51 = track, 52..56 = home column, 57 = finished).
- Colors by slot: 2p = Red (0), Yellow (26); 3p = Red, Green (13), Yellow; 4p = Red, Green, Yellow, Blue (39).
- Safe cells: `{0, 8, 13, 21, 26, 34, 39, 47}` + home column (52..56) and home (57).
- Yard exit on 6 to progress 1. Overshoot past 57 cannot move (exact finish required).
- Captures on non-safe track cells against exactly 1 opponent token of one color (sent to yard). 2+ opponent tokens form a block and are protected.
- Extra turn on: 6, capture, reaching 57.
- Three consecutive 6s cancel turn.
- Turn phases: `ROLL` and `SELECT`. If exactly 1 token is movable on ROLL, server auto-applies in the same request. If 0 movable, turn passes. If multiple movable, enters `SELECT` phase.
- AFK timer (30s): in `ROLL` phase auto-rolls; in `SELECT` phase auto-picks with priority: `capture > reach home (57) > leave yard on 6 > move to safe cell > advance front-most token`.
- Forfeit: 2p remaining wins; 3-4p leaver's tokens removed (-1), game continues; last remaining wins.
- Rewards: Win 60 pts + 25 coins, Loss 10 pts.

### B6c — Online Chess REST + WebSocket
Reuses the GameSession entity, GameEngine interface, STOMP topic `/topic/games/{code}`, forfeit, and match recording.

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/games/{code}` | JWT + room member | Full session state + `chessState` |
| POST | `/api/games/{code}/actions` | JWT + room member | `{type:"MOVE", from:"e2", to:"e4", promotion:"Q"?, expectedVersion}`, `{type:"RESIGN"}`, `{type:"OFFER_DRAW"}`, `{type:"ACCEPT_DRAW"}`, `{type:"DECLINE_DRAW"}` |

**Rules & State:**
- 2 players; server assigns White and Black randomly at start.
- Engine: `chesslib` (1.3.3) for legality, check, checkmate, stalemate, insufficient material, repetition, 50-move rule, castling, en passant, promotion.
- Clocks: 10 minutes (600,000 ms) per player, no increment, kept on the server (`whiteRemainingMs`, `blackRemainingMs`, `turnStartedAtEpochMs`). Only side to move loses time.
- Flag fall: `@Scheduled(fixedDelay = 1000)` detects flag fall (`reason = "TIMEOUT"`).
- Draw offers: max 3 per player per game, 1 pending offer at a time, moving auto-declines. Accepted draw gives `reason = "AGREEMENT"`.
- Resignation: player resigns at any time (`reason = "RESIGNATION"`).
- Leaving room during active game forfeits (`reason = "FORFEIT"`).
- Terminal reasons: `CHECKMATE`, `RESIGNATION`, `TIMEOUT`, `STALEMATE`, `INSUFFICIENT_MATERIAL`, `REPETITION`, `FIFTY_MOVE`, `AGREEMENT`, `FORFEIT`.
- Rewards: Win 70 pts + 30 coins, Loss 10 pts, Draw 30 pts + 10 coins. `MatchResult.DRAW` recorded in MatchPlayer; user stats reflect gamesPlayed + 1, gamesWon unchanged. Room closed on finish.


### Turn timer
- 30-second deadline per turn, reset on each action.
- `@Scheduled(fixedDelay=2000)` auto-rolls for any player whose deadline has passed.
- 3 consecutive auto-plays → forfeit (see Leaving rules below).

### Leaving / Forfeit
- `POST /api/rooms/{code}/leave` during ACTIVE game triggers forfeit.
- 2-player: remaining player wins immediately.
- 3-4 players: leaver's token removed, game continues with remaining players.
- Results recorded via MatchService (mode=ONLINE, no daily cap).
- GameSession status set FINISHED, room set CLOSED after results recorded.

## Running the Server
```powershell
# Dev (H2 in-memory)
cd khel-club-BE; .\mvnw.cmd package -DskipTests -q
java -jar target/khel-club-master-BE-0.0.1-SNAPSHOT.jar

# MySQL profile
$env:DB_URL="jdbc:mysql://..."; $env:DB_USERNAME="..."; $env:DB_PASSWORD="..."; $env:JWT_SECRET="..."
java -jar target/khel-club-master-BE-0.0.1-SNAPSHOT.jar --spring.profiles.active=mysql
```
