Set-Location c:\Users\krish\projects\games\khel-club-BE

$BASE = "http://localhost:8080"

Write-Host "`n=== STEP 1: Get tokens for two users ===" -ForegroundColor Cyan

# User 1 - send OTP
Invoke-RestMethod -Uri "$BASE/api/auth/send-otp" -Method Post -ContentType "application/json" -Body '{"phone":"9000000001"}'

# User 1 - verify OTP -> get token
$r1 = Invoke-RestMethod -Uri "$BASE/api/auth/verify-otp" -Method Post -ContentType "application/json" -Body '{"phone":"9000000001","code":"482619"}'
$T1 = $r1.token
Write-Host "User1 token: $($T1.Substring(0,30))..."

# User 2 - send OTP
Invoke-RestMethod -Uri "$BASE/api/auth/send-otp" -Method Post -ContentType "application/json" -Body '{"phone":"9000000002"}'

# User 2 - verify OTP -> get token
$r2 = Invoke-RestMethod -Uri "$BASE/api/auth/verify-otp" -Method Post -ContentType "application/json" -Body '{"phone":"9000000002","code":"482619"}'
$T2 = $r2.token
Write-Host "User2 token: $($T2.Substring(0,30))..."

Write-Host "`n=== STEP 2: User1 creates a Chess room ===" -ForegroundColor Cyan
$H1 = @{ Authorization = "Bearer $T1" }
$room = Invoke-RestMethod -Uri "$BASE/api/rooms" -Method Post -Headers $H1 -ContentType "application/json" -Body '{"game":"CHESS","maxPlayers":2}'
$CODE = $room.code
Write-Host "Room created: code=$CODE status=$($room.status) players=$($room.players.Count)"

Write-Host "`n=== STEP 3: GET room state ===" -ForegroundColor Cyan
$r = Invoke-RestMethod -Uri "$BASE/api/rooms/$CODE" -Method Get -Headers $H1
Write-Host "Room state: code=$($r.code) host=$($r.hostUserId) status=$($r.status)"
Write-Host "Players: $($r.players | ForEach-Object { "slot=$($_.slot) ready=$($_.ready) isHost=$($_.isHost)" })"

Write-Host "`n=== STEP 4: Wrong code gives 404 ===" -ForegroundColor Cyan
try {
    Invoke-RestMethod -Uri "$BASE/api/rooms/XXXXXX" -Method Post -Headers @{ Authorization = "Bearer $T2" } -ContentType "application/json" -Body '{}'
} catch {
    Write-Host "Expected error: $($_.Exception.Response.StatusCode) - $(($_ | ConvertFrom-Json -ErrorAction SilentlyContinue).message)"
    # Parse body
    $reader = [System.IO.StreamReader]::new($_.Exception.Response.GetResponseStream())
    Write-Host "Body: $($reader.ReadToEnd())"
}

Write-Host "`n=== STEP 5: User2 joins the room ===" -ForegroundColor Cyan
$H2 = @{ Authorization = "Bearer $T2" }
$joined = Invoke-RestMethod -Uri "$BASE/api/rooms/join" -Method Post -Headers $H2 -ContentType "application/json" -Body "{`"code`":`"$CODE`"}"
Write-Host "Joined: players=$($joined.players.Count)"
$joined.players | ForEach-Object { Write-Host "  slot=$($_.slot) ready=$($_.ready) isHost=$($_.isHost) name=$($_.name)" }

Write-Host "`n=== STEP 6: Room is now full - third join should fail ===" -ForegroundColor Cyan
Invoke-RestMethod -Uri "$BASE/api/auth/send-otp" -Method Post -ContentType "application/json" -Body '{"phone":"9000000003"}' | Out-Null
$r3 = Invoke-RestMethod -Uri "$BASE/api/auth/verify-otp" -Method Post -ContentType "application/json" -Body '{"phone":"9000000003","code":"482619"}'
$T3 = $r3.token
$H3 = @{ Authorization = "Bearer $T3" }
try {
    Invoke-RestMethod -Uri "$BASE/api/rooms/join" -Method Post -Headers $H3 -ContentType "application/json" -Body "{`"code`":`"$CODE`"}"
} catch {
    $stream = [System.IO.StreamReader]::new($_.Exception.Response.GetResponseStream())
    $body = $stream.ReadToEnd() | ConvertFrom-Json
    Write-Host "Expected 'Room is full': $($body.message)"
}

Write-Host "`n=== STEP 7: User2 marks ready ===" -ForegroundColor Cyan
$rdy = Invoke-RestMethod -Uri "$BASE/api/rooms/$CODE/ready" -Method Post -Headers $H2 -ContentType "application/json" -Body '{"ready":true}'
Write-Host "After ready: $($rdy.players | ForEach-Object { "slot=$($_.slot) ready=$($_.ready)" })"

Write-Host "`n=== STEP 8: Start game - should succeed (both ready) ===" -ForegroundColor Cyan
$started = Invoke-RestMethod -Uri "$BASE/api/rooms/$CODE/start" -Method Post -Headers $H1 -ContentType "application/json" -Body '{}'
Write-Host "Status after start: $($started.status)"

Write-Host "`n=== STEP 9: Create a second room to test host handover ===" -ForegroundColor Cyan
$r4 = Invoke-RestMethod -Uri "$BASE/api/rooms" -Method Post -Headers $H1 -ContentType "application/json" -Body '{"game":"SNAKES","maxPlayers":4}'
$CODE2 = $r4.code
Write-Host "Room2 code: $CODE2"

# User2 joins room2
$joined2 = Invoke-RestMethod -Uri "$BASE/api/rooms/join" -Method Post -Headers $H2 -ContentType "application/json" -Body "{`"code`":`"$CODE2`"}"
Write-Host "Room2 players before host leaves: $($joined2.players.Count)"
$joined2.players | ForEach-Object { Write-Host "  slot=$($_.slot) isHost=$($_.isHost) name=$($_.name)" }

Write-Host "`n=== STEP 10: Host (User1) leaves - handover to User2 ===" -ForegroundColor Cyan
$afterLeave = Invoke-RestMethod -Uri "$BASE/api/rooms/$CODE2/leave" -Method Post -Headers $H1 -ContentType "application/json" -Body '{}'
Write-Host "After host left:"
$afterLeave.players | ForEach-Object { Write-Host "  slot=$($_.slot) isHost=$($_.isHost) userId=$($_.userId)" }
Write-Host "New hostUserId: $($afterLeave.hostUserId)"

Write-Host "`n=== STEP 11: Both players leave -> room closed ===" -ForegroundColor Cyan
$r5 = Invoke-RestMethod -Uri "$BASE/api/rooms" -Method Post -Headers $H2 -ContentType "application/json" -Body '{"game":"LUDO","maxPlayers":2}'
$CODE3 = $r5.code
Invoke-RestMethod -Uri "$BASE/api/rooms/$CODE3/leave" -Method Post -Headers $H2 -ContentType "application/json" -Body '{}' | Out-Null
$closed = Invoke-RestMethod -Uri "$BASE/api/rooms/$CODE3" -Method Get -Headers $H2
Write-Host "Closed room status: $($closed.status)"

Write-Host "`n=== DONE ===" -ForegroundColor Green
