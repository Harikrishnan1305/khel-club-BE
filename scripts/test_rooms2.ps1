$ErrorActionPreference = "Stop"
$B = "http://localhost:8080"

function Req($method, $path, $headers=$null, $body=$null) {
    $params = @{ Uri="$B$path"; Method=$method }
    if ($headers) { $params.Headers = $headers }
    if ($body)    { $params.Body = $body; $params.ContentType = "application/json" }
    try {
        return Invoke-RestMethod @params
    } catch {
        $resp = $_.Exception.Response
        if ($resp) {
            $stream = $resp.GetResponseStream()
            $reader = [System.IO.StreamReader]::new($stream)
            $json = $reader.ReadToEnd() | ConvertFrom-Json -ErrorAction SilentlyContinue
            return [PSCustomObject]@{ __error=$true; status=[int]$resp.StatusCode; message=$json.message }
        }
        return [PSCustomObject]@{ __error=$true; status=0; message=$_.Exception.Message }
    }
}

function OK($label, $condition) {
    if ($condition) { Write-Host "  PASS $label" -ForegroundColor Green }
    else            { Write-Host "  FAIL $label" -ForegroundColor Red }
}

Write-Host "`n=== Tokens ===" -ForegroundColor Cyan
$rand = Get-Random -Minimum 10000000 -Maximum 99999999
$p1 = "91$rand"; $p2 = "92$rand"; $p3 = "93$rand"
Req "POST" "/api/auth/send-otp" -body "{`"phone`":`"$p1`"}" | Out-Null
$u1 = Req "POST" "/api/auth/verify-otp" -body "{`"phone`":`"$p1`",`"code`":`"482619`"}"
Req "POST" "/api/auth/send-otp" -body "{`"phone`":`"$p2`"}" | Out-Null
$u2 = Req "POST" "/api/auth/verify-otp" -body "{`"phone`":`"$p2`",`"code`":`"482619`"}"
Req "POST" "/api/auth/send-otp" -body "{`"phone`":`"$p3`"}" | Out-Null
$u3 = Req "POST" "/api/auth/verify-otp" -body "{`"phone`":`"$p3`",`"code`":`"482619`"}"
$T1 = $u1.token; $T2 = $u2.token; $T3 = $u3.token
$H1 = @{Authorization="Bearer $T1"}
$H2 = @{Authorization="Bearer $T2"}
$H3 = @{Authorization="Bearer $T3"}
OK "U1 token"      ($T1 -and $T1.Length -gt 10)
OK "U2 token"      ($T2 -and $T2.Length -gt 10)
OK "U3 token"      ($T3 -and $T3.Length -gt 10)

Write-Host "`n=== Invalid game/player count ===" -ForegroundColor Cyan
$bad = Req "POST" "/api/rooms" -headers $H1 -body '{"game":"CHESS","maxPlayers":4}'
OK "Chess maxPlayers=4 rejected (400)" ($bad.__error -and $bad.status -eq 400)

Write-Host "`n=== Create Chess room (U1) ===" -ForegroundColor Cyan
$room = Req "POST" "/api/rooms" -headers $H1 -body '{"game":"CHESS","maxPlayers":2}'
$CODE = $room.code
OK "Room created"              ($room.status -eq "WAITING")
OK "Code is 6 chars"           ($CODE.Length -eq 6)
OK "Host auto-joined slot 0"   ($room.players.Count -eq 1 -and $room.players[0].slot -eq 0)
OK "Host is ready"             ($room.players[0].ready -eq $true)
OK "Host isHost=true"          ($room.players[0].isHost -eq $true)
Write-Host "  Code: $CODE"

Write-Host "`n=== GET room state ===" -ForegroundColor Cyan
$state = Req "GET" "/api/rooms/$CODE" -headers $H1
OK "GET returns same code"     ($state.code -eq $CODE)
OK "hostUserId matches U1"     ($state.hostUserId -eq $u1.user.id)

Write-Host "`n=== Wrong code -> 404 ===" -ForegroundColor Cyan
$r404 = Req "GET" "/api/rooms/ZZZZZZ" -headers $H2
OK "Wrong code is 404"         ($r404.__error -and $r404.status -eq 404)
OK "Message = Room not found"  ($r404.message -eq "Room not found")

Write-Host "`n=== U2 joins room ===" -ForegroundColor Cyan
$joined = Req "POST" "/api/rooms/join" -headers $H2 -body "{`"code`":`"$CODE`"}"
OK "U2 joined (2 players)"     ($joined.players.Count -eq 2)
OK "U2 slot=1"                 (($joined.players | Where-Object {$_.userId -eq $u2.user.id}).slot -eq 1)
OK "U2 not ready yet"          (($joined.players | Where-Object {$_.userId -eq $u2.user.id}).ready -eq $false)

Write-Host "`n=== Room full -> U3 join fails ===" -ForegroundColor Cyan
$full = Req "POST" "/api/rooms/join" -headers $H3 -body "{`"code`":`"$CODE`"}"
OK "Full room is 400"          ($full.__error -and $full.status -eq 400)
OK "Message = Room is full"    ($full.message -eq "Room is full")

Write-Host "`n=== Start before all ready fails ===" -ForegroundColor Cyan
$notReady = Req "POST" "/api/rooms/$CODE/start" -headers $H1 -body '{}'
OK "Start before ready fails"  ($notReady.__error -and $notReady.status -eq 400)

Write-Host "`n=== U2 marks ready ===" -ForegroundColor Cyan
$rdy = Req "POST" "/api/rooms/$CODE/ready" -headers $H2 -body '{"ready":true}'
$u2player = $rdy.players | Where-Object { $_.userId -eq $u2.user.id }
OK "U2 ready=true"             ($u2player.ready -eq $true)

Write-Host "`n=== Non-host start fails ===" -ForegroundColor Cyan
$notHost = Req "POST" "/api/rooms/$CODE/start" -headers $H2 -body '{}'
OK "Non-host start rejected"   ($notHost.__error -and $notHost.status -eq 400)

Write-Host "`n=== Host starts game ===" -ForegroundColor Cyan
$started = Req "POST" "/api/rooms/$CODE/start" -headers $H1 -body '{}'
OK "Status = STARTED"          ($started.status -eq "STARTED")

Write-Host "`n=== Join started room fails ===" -ForegroundColor Cyan
$alreadyStarted = Req "POST" "/api/rooms/join" -headers $H3 -body "{`"code`":`"$CODE`"}"
OK "Join started room fails"   ($alreadyStarted.__error -and $alreadyStarted.status -eq 400)
OK "Message = Game already started" ($alreadyStarted.message -eq "Game already started")

Write-Host "`n=== Host handover on leave ===" -ForegroundColor Cyan
$r2 = Req "POST" "/api/rooms" -headers $H1 -body '{"game":"SNAKES","maxPlayers":4}'
$CODE2 = $r2.code
Req "POST" "/api/rooms/join" -headers $H2 -body "{`"code`":`"$CODE2`"}" | Out-Null
$afterLeave = Req "POST" "/api/rooms/$CODE2/leave" -headers $H1 -body '{}'
$newHost = $afterLeave.players | Where-Object { $_.isHost -eq $true }
OK "Host handed over"          ($newHost -and $newHost.userId -eq $u2.user.id)
OK "New host is ready=true"    ($newHost.ready -eq $true)
OK "New hostUserId in response" ($afterLeave.hostUserId -eq $u2.user.id)

Write-Host "`n=== Last player leaves -> CLOSED ===" -ForegroundColor Cyan
$r3 = Req "POST" "/api/rooms" -headers $H3 -body '{"game":"LUDO","maxPlayers":2}'
$CODE3 = $r3.code
Req "POST" "/api/rooms/$CODE3/leave" -headers $H3 -body '{}' | Out-Null
$closed = Req "GET" "/api/rooms/$CODE3" -headers $H3
OK "Room status = CLOSED"      ($closed.status -eq "CLOSED")

Write-Host "`n=== One active room per user ===" -ForegroundColor Cyan
$rA = Req "POST" "/api/rooms" -headers $H3 -body '{"game":"CHESS","maxPlayers":2}'
$rB = Req "POST" "/api/rooms" -headers $H3 -body '{"game":"CHESS","maxPlayers":2}'
$rAstate = Req "GET" "/api/rooms/$($rA.code)" -headers $H3
OK "Old room auto-left (CLOSED or no U3)" ($rAstate.players.Count -eq 0 -or $rAstate.status -eq "CLOSED")
OK "New room created"          ($rB.code -and $rB.status -eq "WAITING")

Write-Host "`n=== Done ===" -ForegroundColor Cyan
