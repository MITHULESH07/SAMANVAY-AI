<#
.SYNOPSIS
    Starts all Samanvay AI microservices, local voice server, and frontend UI.
.EXAMPLE
    .\start-all.ps1
    .\start-all.ps1 -NoBrowser
    .\start-all.ps1 -NoVoice -NoFrontend
    .\start-all.ps1 -Rebuild
#>
param(
    [switch]$NoBrowser,
    [switch]$NoVoice,
    [switch]$NoChroma,
    [switch]$NoFrontend,
    [switch]$Rebuild
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$springRoot = Join-Path $root "backend-spring"
$frontendRoot = Join-Path $root "frontend"
$logDir = Join-Path $root "logs"

# Load environment variables from backend-spring\.env (if present)
$envFile = Join-Path $springRoot ".env"
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        $line = $_.Trim()
        if (-not $line -or $line.StartsWith("#")) { return }
        $idx = $line.IndexOf("=")
        if ($idx -lt 1) { return }
        $key = $line.Substring(0, $idx).Trim()
        $val = $line.Substring($idx + 1)
        # Strip inline comments only when outside quotes
        if (-not ($val.TrimStart().StartsWith('"') -or $val.TrimStart().StartsWith("'"))) {
            $hashIdx = $val.IndexOf("#")
            if ($hashIdx -ge 0) { $val = $val.Substring(0, $hashIdx) }
        }
        $val = $val.Trim().Trim('"').Trim("'")
        if ($key -and $val -ne "") {
            [System.Environment]::SetEnvironmentVariable($key, $val, "Process")
        }
    }
    Write-Host "Loaded environment variables from backend-spring\.env" -ForegroundColor DarkGray
}

# Ensure all microservices share the same JWT_SECRET and INTERNAL_SERVICE_TOKEN in local dev
if (-not [System.Environment]::GetEnvironmentVariable("JWT_SECRET", "Process")) {
    $b = New-Object byte[] 48
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
    [System.Environment]::SetEnvironmentVariable("JWT_SECRET", [Convert]::ToBase64String($b), "Process")
    Write-Host "Generated shared ephemeral JWT_SECRET for this session (add JWT_SECRET to backend-spring\.env to persist across restarts)." -ForegroundColor Yellow
}
if (-not [System.Environment]::GetEnvironmentVariable("INTERNAL_SERVICE_TOKEN", "Process")) {
    $b = New-Object byte[] 32
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
    [System.Environment]::SetEnvironmentVariable("INTERNAL_SERVICE_TOKEN", (-join ($b | ForEach-Object { $_.ToString("x2") })), "Process")
    Write-Host "Generated shared ephemeral INTERNAL_SERVICE_TOKEN for this session." -ForegroundColor Yellow
}

if (-not (Test-Path $logDir)) {
    New-Item -ItemType Directory -Path $logDir | Out-Null
}

function Test-PortOpen {
    param([int]$Port)
    foreach ($hostAddr in @("127.0.0.1", "::1")) {
        try {
            $family = if ($hostAddr -eq "::1") { [System.Net.Sockets.AddressFamily]::InterNetworkV6 } else { [System.Net.Sockets.AddressFamily]::InterNetwork }
            $client = New-Object System.Net.Sockets.TcpClient($family)
            $async = $client.BeginConnect($hostAddr, $Port, $null, $null)
            $connected = $async.AsyncWaitHandle.WaitOne(250, $false)
            if ($connected -and $client.Connected) {
                $client.EndConnect($async)
                $client.Close()
                return $true
            }
            $client.Close()
        } catch {
            # Ignore IPv6/connection errors and try next address
        }
    }
    return $false
}

$services = @(
    @{ Name = "aadhaar-service";       Port = 8091; Jar = (Join-Path $springRoot "aadhaar-service\target\aadhaar-service-1.0.0.jar") },
    @{ Name = "pan-service";           Port = 8092; Jar = (Join-Path $springRoot "pan-service\target\pan-service-1.0.0.jar") },
    @{ Name = "voter-id-service";      Port = 8093; Jar = (Join-Path $springRoot "voter-id-service\target\voter-id-service-1.0.0.jar") },
    @{ Name = "gov-connector-service"; Port = 8082; Jar = (Join-Path $springRoot "gov-connector-service\target\gov-connector-service-1.0.0.jar") },
    @{ Name = "document-service";      Port = 8083; Jar = (Join-Path $springRoot "document-service\target\document-service-1.0.0.jar") },
    @{ Name = "rag-service";           Port = 8084; Jar = (Join-Path $springRoot "rag-service\target\rag-service-1.0.0.jar") },
    @{ Name = "voice-service";         Port = 8085; Jar = (Join-Path $springRoot "voice-service\target\voice-service-1.0.0.jar") },
    @{ Name = "orchestrator-service";  Port = 8081; Jar = (Join-Path $springRoot "orchestrator-service\target\orchestrator-service-1.0.0.jar") },
    @{ Name = "admin-service";         Port = 8086; Jar = (Join-Path $springRoot "admin-service\target\admin-service-1.0.0.jar") },
    @{ Name = "api-gateway";           Port = 3001; Jar = (Join-Path $springRoot "api-gateway\target\api-gateway-1.0.0.jar") }
)

$missingJars = $services | Where-Object { -not (Test-Path $_.Jar) }
if ($Rebuild -or $missingJars.Count -gt 0) {
    Write-Host "Building Spring Boot microservices with Maven..." -ForegroundColor Cyan
    Push-Location $springRoot
    try {
        mvn package -DskipTests
        if ($LASTEXITCODE -ne 0) {
            throw "Maven build failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
}

Write-Host ""
Write-Host "=====================================================" -ForegroundColor Cyan
Write-Host "  Samanvay AI - Starting All Microservices" -ForegroundColor Cyan
Write-Host "=====================================================" -ForegroundColor Cyan
Write-Host "Logs directory: $logDir" -ForegroundColor DarkGray
Write-Host ""

$started = @()
$skipped = @()

try {
    # 1. Optional Python local voice server (port 8001)
    if (-not $NoVoice) {
        $voicePython = Join-Path $springRoot "voice\.venv\Scripts\python.exe"
        $voiceScript = Join-Path $springRoot "voice\voice_server.py"
        if ((Test-Path $voicePython) -and (Test-Path $voiceScript)) {
            if (Test-PortOpen 8001) {
                Write-Host "  [SKIP] voice-python (port 8001 already in use)" -ForegroundColor DarkYellow
                $skipped += "voice-python:8001"
            } else {
                $outLog = Join-Path $logDir "voice-python.log"
                $errLog = Join-Path $logDir "voice-python.err.log"
                $p = Start-Process -FilePath $voicePython `
                    -ArgumentList "`"$voiceScript`"" `
                    -WorkingDirectory (Split-Path -Parent $voiceScript) `
                    -RedirectStandardOutput $outLog `
                    -RedirectStandardError $errLog `
                    -WindowStyle Hidden `
                    -PassThru
                $started += [pscustomobject]@{ Name = "voice-python"; Port = 8001; Process = $p }
                Write-Host "  [START] voice-python          -> port 8001 (PID $($p.Id))" -ForegroundColor Green
            }
        } else {
            Write-Host "  [SKIP] voice-python (venv or script not found)" -ForegroundColor DarkYellow
        }
    }

    # 1b. Optional Python ChromaDB vector store sidecar (port 8002)
    if (-not $NoChroma) {
        $chromaPython = Join-Path $springRoot "rag-chroma\.venv\Scripts\python.exe"
        $chromaScript = Join-Path $springRoot "rag-chroma\chroma_server.py"
        if ((Test-Path $chromaPython) -and (Test-Path $chromaScript)) {
            if (Test-PortOpen 8002) {
                Write-Host "  [SKIP] chroma-python (port 8002 already in use)" -ForegroundColor DarkYellow
                $skipped += "chroma-python:8002"
            } else {
                $outLog = Join-Path $logDir "chroma-python.log"
                $errLog = Join-Path $logDir "chroma-python.err.log"
                $p = Start-Process -FilePath $chromaPython `
                    -ArgumentList "`"$chromaScript`"" `
                    -WorkingDirectory (Split-Path -Parent $chromaScript) `
                    -RedirectStandardOutput $outLog `
                    -RedirectStandardError $errLog `
                    -WindowStyle Hidden `
                    -PassThru
                $started += [pscustomobject]@{ Name = "chroma-python"; Port = 8002; Process = $p }
                Write-Host "  [START] chroma-python         -> port 8002 (PID $($p.Id))" -ForegroundColor Green
            }
        } else {
            Write-Host "  [SKIP] chroma-python (venv or script not found)" -ForegroundColor DarkYellow
        }
    }

    # 2. Spring Boot microservices
    foreach ($svc in $services) {
        if (Test-PortOpen $svc.Port) {
            Write-Host "  [SKIP] $($svc.Name.PadRight(21)) -> port $($svc.Port) already in use" -ForegroundColor DarkYellow
            $skipped += "$($svc.Name):$($svc.Port)"
            continue
        }
        $outLog = Join-Path $logDir "$($svc.Name).log"
        $errLog = Join-Path $logDir "$($svc.Name).err.log"
        $p = Start-Process -FilePath "java" `
            -ArgumentList "-jar", "`"$($svc.Jar)`"" `
            -WorkingDirectory $springRoot `
            -RedirectStandardOutput $outLog `
            -RedirectStandardError $errLog `
            -WindowStyle Hidden `
            -PassThru
        $started += [pscustomobject]@{ Name = $svc.Name; Port = $svc.Port; Process = $p }
        Write-Host "  [START] $($svc.Name.PadRight(21)) -> port $($svc.Port) (PID $($p.Id))" -ForegroundColor Green
    }

    # 3. Frontend Vite dev server (port 5173)
    if (-not $NoFrontend) {
        if (Test-PortOpen 5173) {
            Write-Host "  [SKIP] frontend              -> port 5173 already in use" -ForegroundColor DarkYellow
            $skipped += "frontend:5173"
        } else {
            $outLog = Join-Path $logDir "frontend.log"
            $errLog = Join-Path $logDir "frontend.err.log"
            $p = Start-Process -FilePath "cmd.exe" `
                -ArgumentList "/c", "npm run dev" `
                -WorkingDirectory $frontendRoot `
                -RedirectStandardOutput $outLog `
                -RedirectStandardError $errLog `
                -WindowStyle Hidden `
                -PassThru
            $started += [pscustomobject]@{ Name = "frontend"; Port = 5173; Process = $p }
            Write-Host "  [START] frontend              -> port 5173 (PID $($p.Id))" -ForegroundColor Green
        }
    }

    # 4. Wait for services to become ready (up to 60s)
    Write-Host ""
    Write-Host "Waiting for services to listen..." -ForegroundColor Cyan
    $deadline = (Get-Date).AddSeconds(60)
    $ready = @{}
    while ((Get-Date) -lt $deadline) {
        $allReady = $true
        foreach ($item in $started) {
            if ($ready.ContainsKey($item.Name)) { continue }
            if ($item.Process.HasExited) {
                $ready[$item.Name] = "EXITED ($($item.Process.ExitCode))"
                continue
            }
            if (Test-PortOpen $item.Port) {
                $ready[$item.Name] = "UP"
            } else {
                $allReady = $false
            }
        }
        if ($allReady) { break }
        Start-Sleep -Milliseconds 500
    }

    Write-Host ""
    Write-Host "Service Status:" -ForegroundColor Cyan
    foreach ($item in $started) {
        $status = if ($ready.ContainsKey($item.Name)) { $ready[$item.Name] } else { "STARTING" }
        $color = if ($status -eq "UP") { "Green" } elseif ($status -like "EXITED*") { "Red" } else { "Yellow" }
        Write-Host ("  {0,-22} http://127.0.0.1:{1,-5} [{2}]" -f $item.Name, $item.Port, $status) -ForegroundColor $color
    }

    Write-Host ""
    if (-not $NoFrontend) {
        Write-Host "Frontend UI:  http://localhost:5173" -ForegroundColor Yellow
    }
    Write-Host "API Gateway:  http://localhost:3001" -ForegroundColor Yellow
    Write-Host ""

    if (-not $NoBrowser) {
        $targetUrl = if (-not $NoFrontend) { "http://localhost:5173" } else { "http://localhost:3001" }
        Start-Process $targetUrl | Out-Null
    }

    if ($started.Count -eq 0) {
        Write-Host "No new processes were started (all ports already active)." -ForegroundColor DarkYellow
        return
    }

    Write-Host "All services running. Press Ctrl+C to stop all started services..." -ForegroundColor Cyan
    while ($true) {
        Start-Sleep -Seconds 2
        $alive = $started | Where-Object { -not $_.Process.HasExited }
        if ($alive.Count -eq 0) {
            Write-Host "All started processes have exited. Check logs in $logDir" -ForegroundColor Yellow
            break
        }
    }
} finally {
    if ($started.Count -gt 0) {
        Write-Host ""
        Write-Host "Stopping started services..." -ForegroundColor Cyan
        foreach ($item in $started) {
            if (-not $item.Process.HasExited) {
                if ($item.Name -eq "frontend") {
                    taskkill /PID $item.Process.Id /T /F 2>$null | Out-Null
                } else {
                    Stop-Process -Id $item.Process.Id -Force -ErrorAction SilentlyContinue
                }
            }
        }
        Write-Host "All started services stopped." -ForegroundColor Green
    }
}
