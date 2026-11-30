$ErrorActionPreference = "Continue"
$B = "http://localhost:8080"
$pass = 0; $fail = 0

function Req($method, $path, $token=$null, $body=$null) {
    $h = @{ "Content-Type" = "application/json" }
    if ($token) { $h["Authorization"] = "Bearer $token" }
    try {
        $p = @{ Uri="$B$path"; Method=$method; Headers=$h }
        if ($body) { $p.Body = $body }
        return Invoke-RestMethod @p
    } catch {
        $r = $_.Exception.Response
        if ($r) {
            $s = $r.GetResponseStream()
            $rd = [System.IO.StreamReader]::new($s)
            $j = $rd.ReadToEnd() | ConvertFrom-Json -EA SilentlyContinue
            return [PSCustomObject]@{ __err=$true; status=[int]$r.StatusCode; message=$j.message }
        }
        return [PSCustomObject]@{ __err=$true; status=0; message=$_.Exception.Message }
    }
}

function OK($label, $cond) {
    if ($cond) { Write-Host "  PASS $label" -FG Green; $script:pass++ }
    else        { Write-Host "  FAIL $label" -FG Red;  $script:fail++ }
}

# ── Fresh phones each run ────────────────────────────────────────────────────
$r = Get-Random -Min 10000000 -Max 99999999
$ph = @("81$r", "82$r", "83$r", "84$r")

Write-Host "`n=== Auth ===" -FG Cyan
$tokens = @()
foreach ($p in $ph) {
    Req POST "/api/auth/send-otp" -body "{`"phone`":`"$p`"}" | Out-Null
    $a = Req POST "/api/auth/verify-otp" -body "{`"phone`":`"$p`",`"code`":`"482619`"}"
    $tokens += $a.token
}
OK "4 tokens" ($tokens.Count -eq 4 -and ($tokens | Where-Object { $_.Length -gt 10 }).Count -eq 4)

$T1=$tokens[0]; $T2=$tokens[1]; $T3=$tokens[2]; $T4=$tokens[3]

# ── Cannot queue if in a room ─────────────────────────────────────────────────
Write-Host "`n=== Block: user in room cannot queue ===" -FG Cyan
$rm = Req POST "/api/rooms" -token $T1 -body '{"game":"LUDO","maxPlayers":2}'
$rmCode = $rm.code
$res = Req POST "/api/matchmaking/join" -token $T1 -body '{"game":"LUDO","players":2}'
OK "in-room user rejected (400)" ($res.__err -and $res.status -eq 400 -and $res.message -like "*Leave your current room*")
# Leave the room before proceeding
Req POST "/api/rooms/$rmCode/leave" -token $T1 | Out-Null

# ── 2-player Ludo match ────────────────────────────────────────────────────────
Write-Host "`n=== 2-player Ludo match ===" -FG Cyan
$j1 = Req POST "/api/matchmaking/join" -token $T1 -body '{"game":"LUDO","players":2}'
OK "U1 SEARCHING" ($j1.state -eq "SEARCHING")

# Cannot queue twice (idempotent, stays SEARCHING)
$j1b = Req POST "/api/matchmaking/join" -token $T1 -body '{"game":"LUDO","players":2}'
OK "U1 double-queue idempotent" ($j1b.state -eq "SEARCHING")

$j2 = Req POST "/api/matchmaking/join" -token $T2 -body '{"game":"LUDO","players":2}'
OK "U2 SEARCHING" ($j2.state -eq "SEARCHING")

# Wait for the scheduler to match (runs every 2s)
Write-Host "  Waiting up to 8s for match..." -FG DarkGray
$matched = $false
for ($i = 0; $i -lt 8; $i++) {
    Start-Sleep -Seconds 1
    $s1 = Req GET "/api/matchmaking/status" -token $T1
    if ($s1.state -eq "MATCHED") { $matched = $true; break }
}
OK "U1 MATCHED" ($matched)
$s2 = Req GET "/api/matchmaking/status" -token $T2
OK "U2 MATCHED" ($s2.state -eq "MATCHED")
OK "Same room code" ($s1.roomCode -eq $s2.roomCode -and $s1.roomCode.Length -eq 6)

if ($s1.roomCode) {
    $room2 = Req GET "/api/rooms/$($s1.roomCode)" -token $T1
    OK "Room STARTED" ($room2.status -eq "STARTED")
    OK "Room 2 players" ($room2.players.Count -eq 2)
    OK "All players ready" (($room2.players | Where-Object { $_.ready }).Count -eq 2)
}

# ── Cancel before match ────────────────────────────────────────────────────────
Write-Host "`n=== Cancel before match ===" -FG Cyan
$cj = Req POST "/api/matchmaking/join" -token $T3 -body '{"game":"CHESS","players":2}'
OK "T3 SEARCHING chess" ($cj.state -eq "SEARCHING")
$cc = Req POST "/api/matchmaking/cancel" -token $T3
OK "T3 cancel -> IDLE" ($cc.state -eq "IDLE")
$cs = Req GET "/api/matchmaking/status" -token $T3
OK "T3 status IDLE after cancel" ($cs.state -eq "IDLE")

# ── 4-player Ludo match ────────────────────────────────────────────────────────
Write-Host "`n=== 4-player Ludo match ===" -FG Cyan
# Leave previous 2p match room and reset state
if ($s1.roomCode) {
    Req POST "/api/rooms/$($s1.roomCode)/leave" -token $T1 | Out-Null
    Req POST "/api/rooms/$($s1.roomCode)/leave" -token $T2 | Out-Null
}
Req POST "/api/matchmaking/cancel" -token $T1 | Out-Null
Req POST "/api/matchmaking/cancel" -token $T2 | Out-Null

$m1 = Req POST "/api/matchmaking/join" -token $T1 -body '{"game":"LUDO","players":4}'
$m2 = Req POST "/api/matchmaking/join" -token $T2 -body '{"game":"LUDO","players":4}'
$m3 = Req POST "/api/matchmaking/join" -token $T3 -body '{"game":"LUDO","players":4}'
$m4 = Req POST "/api/matchmaking/join" -token $T4 -body '{"game":"LUDO","players":4}'
OK "All 4 joined queues" ($m1.state -eq "SEARCHING" -and $m2.state -eq "SEARCHING" -and $m3.state -eq "SEARCHING" -and $m4.state -eq "SEARCHING")

$matched4 = $false
for ($i = 0; $i -lt 8; $i++) {
    Start-Sleep -Seconds 1
    $s = Req GET "/api/matchmaking/status" -token $T1
    if ($s.state -eq "MATCHED") { $matched4 = $true; $r4code = $s.roomCode; break }
}
OK "4p MATCHED" $matched4
if ($r4code) {
    $room4 = Req GET "/api/rooms/$r4code" -token $T1
    OK "4p Room STARTED" ($room4.status -eq "STARTED")
    OK "4p Room 4 players" ($room4.players.Count -eq 4)
}

# ── Timeout ───────────────────────────────────────────────────────────────────
Write-Host "`n=== Timeout ===" -FG Cyan
# T4 leaves the 4p room and resets state before testing timeout alone
if ($r4code) {
    Req POST "/api/rooms/$r4code/leave" -token $T4 | Out-Null
}
Req POST "/api/matchmaking/cancel" -token $T4 | Out-Null

$tj = Req POST "/api/matchmaking/join" -token $T4 -body '{"game":"CARROM","players":2}'
OK "T4 joined CARROM queue" ($tj.state -eq "SEARCHING")

Write-Host "  Waiting for timeout..." -FG DarkGray
$timedOut = $false
for ($i = 0; $i -lt 10; $i++) {
    Start-Sleep -Seconds 1
    $ts = Req GET "/api/matchmaking/status" -token $T4
    if ($ts.state -eq "TIMED_OUT") {
        $timedOut = $true
        break
    }
}
OK "T4 transitioned to TIMED_OUT" $timedOut

# ── Invalid players config ─────────────────────────────────────────────────────
Write-Host "`n=== Validation ===" -FG Cyan
$inv = Req POST "/api/matchmaking/join" -token $T3 -body '{"game":"CHESS","players":4}'
OK "Chess/4 rejected (400)" ($inv.__err -and $inv.status -eq 400)

Write-Host "`n=== Done === PASS=$pass  FAIL=$fail" -FG $(if ($fail -eq 0) { 'Green' } else { 'Red' })
