# Integration test for B6c - online Chess game session.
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
        $resp = Invoke-RestMethod -Method $Method -Uri $Url -Headers $headers -Body $bodyJson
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
Invoke-Api "POST" "$BASE/auth/send-otp" @{ phone = "9100000071" } | Out-Null
$auth1 = Invoke-Api "POST" "$BASE/auth/verify-otp" @{ phone = "9100000071"; code = $DEV_OTP }
Invoke-Api "POST" "$BASE/auth/send-otp" @{ phone = "9100000072" } | Out-Null
$auth2 = Invoke-Api "POST" "$BASE/auth/verify-otp" @{ phone = "9100000072"; code = $DEV_OTP }

Assert-NotNull $auth1.token "User1 token"
Assert-NotNull $auth2.token "User2 token"
$T1 = $auth1.token
$T2 = $auth2.token

# 2. Create room
Write-Host "`n=== Creating Chess room ===" -ForegroundColor Cyan
$room = Invoke-Api "POST" "$BASE/rooms" @{ game = "CHESS"; maxPlayers = 2 } -Token $T1
Assert-NotNull $room.code "Room created"
$CODE = $room.code
Write-Host "  Room code: $CODE"

# 3. User2 joins and marks ready
Write-Host "`n=== User2 joins and sets ready ===" -ForegroundColor Cyan
$joined = Invoke-Api "POST" "$BASE/rooms/join" @{ code = $CODE } -Token $T2
Assert-Eq $joined.players.Count 2 "2 players in room"
Invoke-Api "POST" "$BASE/rooms/$CODE/ready" @{ ready = $true } -Token $T2 | Out-Null

# 4. Host starts game
Write-Host "`n=== Starting Chess game ===" -ForegroundColor Cyan
$started = Invoke-Api "POST" "$BASE/rooms/$CODE/start" -Token $T1
Assert-Eq $started.status "STARTED" "Room status STARTED"

Start-Sleep -Milliseconds 500

# 5. Fetch initial game state
Write-Host "`n=== Initial Chess game state ===" -ForegroundColor Cyan
$gs = Invoke-Api "GET" "$BASE/games/$CODE" -Token $T1
Assert-NotNull $gs "Game state returned"
Assert-Eq $gs.status "ACTIVE" "Session ACTIVE"
Assert-Eq $gs.version 0 "Initial version=0"
Assert-NotNull $gs.chessState "Chess state present"

$whiteSlot = $gs.chessState.whiteSlot
Write-Host "  White is slot $whiteSlot"
Assert-Eq $gs.currentPlayerIndex $whiteSlot "Current player is White"

$whiteToken = if ($whiteSlot -eq 0) { $T1 } else { $T2 }
$blackToken = if ($whiteSlot -eq 0) { $T2 } else { $T1 }
$blackSlot = 1 - $whiteSlot

# 6. Out-of-turn rejection: Black tries to move first
Write-Host "`n=== Out-of-turn MOVE rejection ===" -ForegroundColor Cyan
$badMove = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{
    type = "MOVE"
    from = "e7"
    to = "e5"
    expectedVersion = $gs.version
} -Token $blackToken
Assert-Eq ($null -eq $badMove) $true "Out-of-turn rejected"

# 7. Legal move 1: White plays e2 -> e4
Write-Host "`n=== White plays e2 -> e4 ===" -ForegroundColor Cyan
$m1 = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{
    type = "MOVE"
    from = "e2"
    to = "e4"
    expectedVersion = $gs.version
} -Token $whiteToken
Assert-NotNull $m1 "Move 1 accepted"
Assert-Eq $m1.version 1 "Version incremented to 1"
Assert-Eq $m1.currentPlayerIndex $blackSlot "Now Black's turn"
Assert-Eq $m1.chessState.lastMove.san "e4" "SAN is e4"

# 8. Stale-version 409 rejection: Black sends move with expectedVersion 0
Write-Host "`n=== Stale-version 409 rejection ===" -ForegroundColor Cyan
$staleMove = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{
    type = "MOVE"
    from = "e7"
    to = "e5"
    expectedVersion = 0
} -Token $blackToken
Assert-Eq ($null -eq $staleMove) $true "Stale version rejected (HTTP 409)"

# 9. Legal move 2: Black plays e7 -> e5
Write-Host "`n=== Black plays e7 -> e5 ===" -ForegroundColor Cyan
$m2 = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{
    type = "MOVE"
    from = "e7"
    to = "e5"
    expectedVersion = $m1.version
} -Token $blackToken
Assert-NotNull $m2 "Move 2 accepted"
Assert-Eq $m2.version 2 "Version incremented to 2"
Assert-Eq $m2.currentPlayerIndex $whiteSlot "Now White's turn"
Assert-Eq $m2.chessState.lastMove.san "e5" "SAN is e5"

# 10. Resignation
Write-Host "`n=== White resigns ===" -ForegroundColor Cyan
$resigned = Invoke-Api "POST" "$BASE/games/$CODE/actions" @{
    type = "RESIGN"
    expectedVersion = $m2.version
} -Token $whiteToken
Assert-NotNull $resigned "Resign accepted"
Assert-Eq $resigned.status "FINISHED" "Session status FINISHED"
Assert-Eq $resigned.winnerIndex $blackSlot "Black won"
Assert-Eq $resigned.chessState.result "BLACK_WINS" "Result is BLACK_WINS"
Assert-Eq $resigned.chessState.reason "RESIGNATION" "Reason is RESIGNATION"

# 11. Room verified closed
Write-Host "`n=== Verifying room closed ===" -ForegroundColor Cyan
$finalRoom = Invoke-Api "GET" "$BASE/rooms/$CODE" -Token $T1
Assert-Eq $finalRoom.status "CLOSED" "Room closed"

Write-Host "`nSUCCESS: All B6c Chess integration tests passed!`n" -ForegroundColor Green
