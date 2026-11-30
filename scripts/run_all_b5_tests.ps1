$ErrorActionPreference = "Continue"

Write-Host "Starting Spring Boot server..." -ForegroundColor Yellow
$proc = Start-Process -FilePath "java" -ArgumentList "-jar target/khel-club-master-BE-0.0.1-SNAPSHOT.jar" -WorkingDirectory "c:\Users\krish\projects\games\khel-club-BE" -RedirectStandardError "c:\Users\krish\projects\games\khel-club-BE\server_err.log" -RedirectStandardOutput "c:\Users\krish\projects\games\khel-club-BE\server_out.log" -PassThru

try {
    $ready = $false
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Seconds 1
        try {
            $resp = Invoke-RestMethod -Uri "http://localhost:8080/api/health" -Method Get -TimeoutSec 2 -ErrorAction Stop
            if ($resp.status -eq "ok") {
                $ready = $true
                Write-Host "Server is ready! (took $($i+1)s)" -ForegroundColor Green
                break
            }
        } catch {}
    }

    if (-not $ready) {
        Write-Host "Server failed to start within 30s" -ForegroundColor Red
        if (Test-Path "c:\Users\krish\projects\games\khel-club-BE\server_err.log") {
            Write-Host "=== SERVER ERR ===" -ForegroundColor Red
            Get-Content "c:\Users\krish\projects\games\khel-club-BE\server_err.log"
        }
        if (Test-Path "c:\Users\krish\projects\games\khel-club-BE\server_out.log") {
            Write-Host "=== SERVER OUT ===" -ForegroundColor Yellow
            Get-Content "c:\Users\krish\projects\games\khel-club-BE\server_out.log" -Tail 30
        }
        exit 1
    }

    Write-Host "`n==========================================" -ForegroundColor Cyan
    Write-Host " RUNNING B5 MATCHMAKING REST TESTS (PS)   " -ForegroundColor Cyan
    Write-Host "==========================================" -ForegroundColor Cyan
    . .\scripts\test_matchmaking.ps1

    Write-Host "`n==========================================" -ForegroundColor Cyan
    Write-Host " RUNNING B5 MATCHMAKING STOMP TEST (Node) " -ForegroundColor Cyan
    Write-Host "==========================================" -ForegroundColor Cyan
    node .\scripts\test_mm_ws.mjs

} finally {
    Write-Host "`nStopping server process (PID $($proc.Id))..." -ForegroundColor Yellow
    Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
    Get-Process java -ErrorAction SilentlyContinue | Where-Object { $_.Id -eq $proc.Id } | Stop-Process -Force -ErrorAction SilentlyContinue
    Write-Host "Server stopped." -ForegroundColor Green
}
