# Integration test for B6b - online server-authoritative Ludo.
# Requires the backend running on localhost:8080 with dev OTP (482619).

$BASE = "http://localhost:8080/api"
$DEV_OTP = "482619"

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Url,
        [object]$Body,
        [string]$Token
    )
    $headers = @{ "Content-Type" = "application/json" }
    if ($Token) { $headers["Authorization"] = "Bearer $Token" }
    $bodyJson = if ($Body) { $Body | ConvertTo-Json -Depth 10 } else { $null }
    try {
        $resp = Invoke-RestMethod -Method $Method -Uri $Url -Headers $headers -Body $bodyJson -ErrorVariable err
        return $resp
    } catch {
        $status = $_.Exception.Response.StatusCode.value__
        $msgText = $_.Exception.Message
        if ($_.ErrorDetails -and $_.ErrorDetails.Message) {
            try {
                $parsed = $_.ErrorDetails.Message | ConvertFrom-Json
                if ($parsed.message) { $msgText = $parsed.message }
            } catch {}
        }
        Write-Host "  HTTP $status : $msgText" -ForegroundColor Yellow
        return $null
    }
}

function Assert-Eq {
    param($Actual, $Expected, $Label)
    if ($Actual -ne $Expected) {
        Write-Host "FAIL $Label : expected '$Expected' got '$Actual'" -ForegroundColor Red
        exit 1
    }
    Write-Host "  OK  $Label" -ForegroundColor Green
}

function Assert-NotNull {
    param($Actual, $Label)
    if ($null -eq $Actual) {
        Write-Host "FAIL $Label : expected non-null" -ForegroundColor Red
        exit 1
    }
    Write-Host "  OK  $Label" -ForegroundColor Green
}

# 1. Register two users
Write-Host "`n=== Registering users ===" -ForegroundColor Cyan
Invoke-Api "POST" "$BASE/auth/send-otp" @{ phone = "9100000041" } | Out-Null
$auth1 = Invoke-Api "POST" "$BASE/auth/verify-otp" @{ phone = "9100000041"; code = $DEV_OTP }
Invoke-Api "POST" "$BASE/auth/send-otp" @{ phone = "9100000042" } | Out-Null
$auth2 = Invoke-Api "POST" "$BASE/auth/verify-otp" @{ phone = "9100000042"; code = $DEV_OTP }

Assert-NotNull $auth1.token "User1 token"
Assert-NotNull $auth2.token "User2 token"
$T1 = $auth1.token
$T2 = $auth2.token

# Record starting points & coins
$u1Before = Invoke-Api "GET" "$BASE/users/me" -Token $T1
$u2Before = Invoke-Api "GET" "$BASE/users/me" -Token $T2

# 2. Create Ludo room
Write-Host "`n=== Creating Ludo room ===" -ForegroundColor Cyan
$room = Invoke-Api "POST" "$BASE/rooms" @{ game = "LUDO"; maxPlayers = 2 } -Token $T1
Assert-NotNull $room.code "Room created"
$CODE = $room.code
Write-Host "  Room code: $CODE"

# 3. User2 joins
Write-Host "`n=== User2 joins ===" -ForegroundColor Cyan
$joined = Invoke-Api "POST" "$BASE/rooms/join" @{ code = $CODE } -Token $T2
Assert-Eq $joined.players.Count 2 "2 players in room"

# 4. User2 marks ready
Invoke-Api "POST" "$BASE/rooms/$CODE/ready" @{ ready = $true } -Token $T2 | Out-Null

# 5. Host starts game
Write-Host "`n=== Starting Ludo game ===" -ForegroundColor Cyan
$started = Invoke-Api "POST" "$BASE/rooms/$CODE/start" -Token $T1
Assert-Eq $started.status "STARTED" "Room status STARTED"

Start-Sleep -Milliseconds 500

# 6. Fetch initial game state
Write-Host "`n=== Initial game state ===" -ForegroundColor Cyan
$gs = Invoke-Api "GET" "$BASE/games/$CODE" -Token $T1
Assert-NotNull $gs "Game state returned"
Assert-Eq $gs.status "ACTIVE" "Session ACTIVE"
Assert-Eq $gs.version 0 "Initial version=0"
Assert-Eq $gs.currentPlayerIndex 0 "Player0 starts"
Assert-NotNull $gs.ludoState "Ludo state present"
Assert-Eq $gs.ludoState.phase "ROLL" "Initial phase ROLL"
Assert-Eq $gs.ludoState.tokenProgress.Count 2 "2 player token sets"

# 7. Out-of-turn rejection
Write-Host "`n=== Out-of-turn action rejection ===" -ForegroundColor Cyan
$badRoll = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{ type = "ROLL"; expectedVersion = $gs.version } -Token $T2
if ($null -eq $badRoll) {
    Write-Host "  OK  Out-of-turn rejected" -ForegroundColor Green
} else {
    Write-Host "FAIL Out-of-turn was NOT rejected!" -ForegroundColor Red
    exit 1
}

# 8. Stale version rejection
Write-Host "`n=== Stale version rejection (409) ===" -ForegroundColor Cyan
$staleRoll = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{ type = "ROLL"; expectedVersion = 9999 } -Token $T1
if ($null -eq $staleRoll) {
    Write-Host "  OK  Stale version rejected" -ForegroundColor Green
} else {
    Write-Host "FAIL Stale version was NOT rejected!" -ForegroundColor Red
    exit 1
}

# 9. Play turns (ROLL and MOVE)
Write-Host "`n=== Playing Ludo game ===" -ForegroundColor Cyan

$winner = $null
$maxActions = 1000
$actionCount = 0

while (($null -eq $winner) -and ($actionCount -lt $maxActions)) {
    $gs = Invoke-Api "GET" "$BASE/games/$CODE" -Token $T1
    if ($null -eq $gs) {
        Write-Host "  GET returned null - checking if finished"
        break
    }
    if ($gs.status -eq "FINISHED") {
        $winner = $gs.winnerIndex
        break
    }

    $curIdx = $gs.currentPlayerIndex
    $tok = if ($curIdx -eq 0) { $T1 } else { $T2 }
    $ver = $gs.version

    if ($gs.ludoState.phase -eq "SELECT") {
        # Choose movable token
        $movable = $gs.ludoState.movableTokenIds
        $chosenToken = $movable[0]
        $result = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{ type = "MOVE"; tokenId = $chosenToken; expectedVersion = $ver } -Token $tok
    } else {
        # ROLL phase
        $result = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{ type = "ROLL"; expectedVersion = $ver } -Token $tok
    }

    $actionCount++

    if ($null -ne $result) {
        if ($null -ne $result.winnerIndex) {
            $winner = $result.winnerIndex
        }
    }
}

if ($null -ne $winner) {
    Write-Host "  OK  Ludo game finished! Winner = player#$winner (after $actionCount actions)" -ForegroundColor Green
} else {
    Write-Host "  NOTE: Reached $actionCount actions without finish (normal for long games). Testing forfeit to finish." -ForegroundColor Yellow
    # Trigger forfeit by user2 leaving
    Invoke-Api "POST" "$BASE/rooms/$CODE/leave" @{} -Token $T2 | Out-Null
    Start-Sleep -Milliseconds 500
    $finalGs = Invoke-Api "GET" "$BASE/games/$CODE" -Token $T1
    Assert-Eq $finalGs.status "FINISHED" "Forfeit marks game FINISHED"
    Assert-Eq $finalGs.winnerIndex 0 "Remaining player wins"
    $winner = 0
}

# 10. Verify match rewards and closed room
Write-Host "`n=== Verifying rewards & closed room ===" -ForegroundColor Cyan
$u1After = Invoke-Api "GET" "$BASE/users/me" -Token $T1
$u2After = Invoke-Api "GET" "$BASE/users/me" -Token $T2

if ($winner -eq 0) {
    $ptsDiff = $u1After.points - $u1Before.points
    $coinsDiff = $u1After.coins - $u1Before.coins
    Assert-Eq $ptsDiff 60 "Winner earned 60 points"
    Assert-Eq $coinsDiff 25 "Winner earned 25 coins"
    $loserPtsDiff = $u2After.points - $u2Before.points
    Assert-Eq $loserPtsDiff 10 "Loser earned 10 points"
} else {
    $ptsDiff = $u2After.points - $u2Before.points
    $coinsDiff = $u2After.coins - $u2Before.coins
    Assert-Eq $ptsDiff 60 "Winner earned 60 points"
    Assert-Eq $coinsDiff 25 "Winner earned 25 coins"
}

# Room should be closed
$roomCheck = Invoke-Api "GET" "$BASE/rooms/$CODE" -Token $T1
Assert-Eq $roomCheck.status "CLOSED" "Room status is CLOSED"

Write-Host "`n=== ALL B6b LUDO TESTS PASSED ===" -ForegroundColor Green
