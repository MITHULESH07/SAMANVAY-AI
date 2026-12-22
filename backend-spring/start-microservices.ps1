# Start all Samanvay AI Spring Boot Microservices
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path

$services = @(
    @{ Name = "aadhaar-service";       Port = 8091; Jar = "$root\aadhaar-service\target\aadhaar-service-1.0.0.jar" },
    @{ Name = "pan-service";           Port = 8092; Jar = "$root\pan-service\target\pan-service-1.0.0.jar" },
    @{ Name = "voter-id-service";      Port = 8093; Jar = "$root\voter-id-service\target\voter-id-service-1.0.0.jar" },
    @{ Name = "gov-connector-service"; Port = 8082; Jar = "$root\gov-connector-service\target\gov-connector-service-1.0.0.jar" },
    @{ Name = "document-service";      Port = 8083; Jar = "$root\document-service\target\document-service-1.0.0.jar" },
    @{ Name = "rag-service";           Port = 8084; Jar = "$root\rag-service\target\rag-service-1.0.0.jar" },
    @{ Name = "voice-service";         Port = 8085; Jar = "$root\voice-service\target\voice-service-1.0.0.jar" },
    @{ Name = "orchestrator-service";  Port = 8081; Jar = "$root\orchestrator-service\target\orchestrator-service-1.0.0.jar" },
    @{ Name = "admin-service";         Port = 8086; Jar = "$root\admin-service\target\admin-service-1.0.0.jar" },
    @{ Name = "api-gateway";           Port = 3001; Jar = "$root\api-gateway\target\api-gateway-1.0.0.jar" }
)

Write-Host "Starting Samanvay AI Spring Boot Microservices..." -ForegroundColor Cyan
$procs = @()
foreach ($svc in $services) {
    if (-not (Test-Path $svc.Jar)) {
        Write-Error "Missing JAR: $($svc.Jar). Run 'mvn package -DskipTests' inside backend-spring first."
    }
    $p = Start-Process -FilePath "java" -ArgumentList "-jar", $svc.Jar -WorkingDirectory $root -PassThru -NoNewWindow
    $procs += $p
    Write-Host "  Started $($svc.Name) on port $($svc.Port) (PID $($p.Id))" -ForegroundColor Green
}

Write-Host "`nAPI Gateway is listening on http://localhost:3001" -ForegroundColor Yellow
Write-Host "Press Ctrl+C to stop all services..."
try {
    Wait-Process -Id ($procs | ForEach-Object { $_.Id })
} finally {
    foreach ($p in $procs) {
        if (-not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue }
    }
}
