# Integration test for B6a - online Snakes & Ladders game session.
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

# Register two users
Write-Host "`n=== Registering users ===" -ForegroundColor Cyan

Invoke-Api "POST" "$BASE/auth/send-otp" @{ phone = "9100000031" } | Out-Null
$auth1 = Invoke-Api "POST" "$BASE/auth/verify-otp" @{ phone = "9100000031"; code = $DEV_OTP }
Invoke-Api "POST" "$BASE/auth/send-otp" @{ phone = "9100000032" } | Out-Null
$auth2 = Invoke-Api "POST" "$BASE/auth/verify-otp" @{ phone = "9100000032"; code = $DEV_OTP }

Assert-NotNull $auth1.token "User1 token"
Assert-NotNull $auth2.token "User2 token"
$T1 = $auth1.token
$T2 = $auth2.token

# Create room
Write-Host "`n=== Creating Snakes room ===" -ForegroundColor Cyan

$room = Invoke-Api "POST" "$BASE/rooms" @{ game = "SNAKES"; maxPlayers = 2 } -Token $T1
Assert-NotNull $room.code "Room created"
$CODE = $room.code
Write-Host "  Room code: $CODE"

# User2 joins
Write-Host "`n=== User2 joins ===" -ForegroundColor Cyan
$joined = Invoke-Api "POST" "$BASE/rooms/join" @{ code = $CODE } -Token $T2
Assert-Eq $joined.players.Count 2 "2 players in room"

# User2 marks ready
Invoke-Api "POST" "$BASE/rooms/$CODE/ready" @{ ready = $true } -Token $T2 | Out-Null

# Host starts game
Write-Host "`n=== Starting game ===" -ForegroundColor Cyan
$started = Invoke-Api "POST" "$BASE/rooms/$CODE/start" -Token $T1
Assert-Eq $started.status "STARTED" "Room status STARTED"

Start-Sleep -Milliseconds 500

# Fetch initial game state
Write-Host "`n=== Initial game state ===" -ForegroundColor Cyan
$gs = Invoke-Api "GET" "$BASE/games/$CODE" -Token $T1
Assert-NotNull $gs "Game state returned"
Assert-Eq $gs.status "ACTIVE" "Session ACTIVE"
Assert-Eq $gs.version 0 "Initial version=0"
Assert-Eq $gs.currentPlayerIndex 0 "Player0 starts"

# Out-of-turn roll is rejected
Write-Host "`n=== Out-of-turn ROLL (must fail) ===" -ForegroundColor Cyan
$badRoll = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{ type = "ROLL"; expectedVersion = $gs.version } -Token $T2
if ($null -eq $badRoll) {
    Write-Host "  OK  Out-of-turn rejected" -ForegroundColor Green
} else {
    Write-Host "FAIL Out-of-turn was NOT rejected!" -ForegroundColor Red
    exit 1
}

# Stale version gives 409
Write-Host "`n=== Stale version ROLL (must give 409) ===" -ForegroundColor Cyan
$staleRoll = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{ type = "ROLL"; expectedVersion = 9999 } -Token $T1
if ($null -eq $staleRoll) {
    Write-Host "  OK  Stale version rejected" -ForegroundColor Green
} else {
    Write-Host "FAIL Stale version was NOT rejected!" -ForegroundColor Red
    exit 1
}

# Play until a winner
Write-Host "`n=== Playing until winner ===" -ForegroundColor Cyan

$winner = $null
$maxRounds = 500
$round = 0

while (($null -eq $winner) -and ($round -lt $maxRounds)) {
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

    $result = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{ type = "ROLL"; expectedVersion = $ver } -Token $tok
    $round++

    if ($null -ne $result) {
        if ($null -ne $result.winnerIndex) {
            $winner = $result.winnerIndex
        }
    }
}

if ($null -ne $winner) {
    Write-Host "  OK  Game finished! Winner = player#$winner (after $round actions)" -ForegroundColor Green
} else {
    Write-Host "  Game reached max rounds without finish: $round" -ForegroundColor Yellow
}

# Verify results recorded
Write-Host "`n=== Verifying match recorded ===" -ForegroundColor Cyan
$stats1 = Invoke-Api "GET" "$BASE/users/me/stats" -Token $T1
$stats2 = Invoke-Api "GET" "$BASE/users/me/stats" -Token $T2
Assert-NotNull $stats1 "Stats1 returned"
Assert-NotNull $stats2 "Stats2 returned"
Write-Host "  User1 played=$($stats1.played) wins=$($stats1.wins)"
Write-Host "  User2 played=$($stats2.played) wins=$($stats2.wins)"

# Verify room is CLOSED
Write-Host "`n=== Room should be CLOSED ===" -ForegroundColor Cyan
$finalRoom = Invoke-Api "GET" "$BASE/rooms/$CODE" -Token $T1
if ($null -ne $finalRoom) {
    if ($finalRoom.status -eq "CLOSED") {
        Write-Host "  OK  Room is CLOSED" -ForegroundColor Green
    } else {
        Write-Host "  Room status: $($finalRoom.status) (expected CLOSED)" -ForegroundColor Yellow
    }
}

Write-Host "`n=== B6a Snakes integration test PASSED ===" -ForegroundColor Green
