# Starts TrimMe locally with one command (Windows PowerShell, Docker Desktop). Stop it with scripts\stop-local.ps1.
#   powershell -ExecutionPolicy Bypass -File scripts\start-local.ps1
#
#   1. checks Java and Docker;
#   2. uses http://trimme.test if it is in the Windows hosts file (adds it when run as Administrator), else localhost;
#   3. starts PostgreSQL 17 and Redis 8 in Docker, on free ports (5432 and 6379, or the next free ones);
#   4. starts the service in the background and waits until it is healthy;
#   5. prints the portal and Swagger URLs, an API key and the first admin's password.
# Log: target\local-run.log. Optional: APP_SECURITY_BOOTSTRAP_CLIENT_KEY, APP_ADMIN_EMAIL, APP_ADMIN_INITIAL_PASSWORD,
# TRIMME_PG_PORT, TRIMME_REDIS_PORT, TRIMME_APP_PORT.
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")     # the repository root, where pom.xml and mvnw.cmd are

$pg = "trimme-pg"; $redis = "trimme-redis"
$pidFile = "target\local-run.pid"; $logFile = "target\local-run.log"

function Test-PortInUse([int]$Port) {
    $c = New-Object System.Net.Sockets.TcpClient
    try { $c.Connect("127.0.0.1", $Port); return $true } catch { return $false } finally { $c.Dispose() }
}
function Get-FreePort([int]$Port) { while (Test-PortInUse $Port) { $Port++ }; return $Port }

if ((Test-Path $pidFile) -and (Get-Process -Id (Get-Content $pidFile) -ErrorAction SilentlyContinue)) {
    Write-Host "TrimMe is already running (PID $(Get-Content $pidFile)). Stop it with scripts\stop-local.ps1."; exit 0
}

# 1. Tools
if (-not (Get-Command java -ErrorAction SilentlyContinue)) { throw "Java not found: install JDK 21 or newer." }
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw "Docker not found: install Docker Desktop." }
docker info *> $null
if ($LASTEXITCODE -ne 0) { throw "Docker is installed but not running: start Docker Desktop." }

# 2. Domain name
$hostsFile = "$env:SystemRoot\System32\drivers\etc\hosts"
$appHost = "localhost"
if (Select-String -Path $hostsFile -Pattern '^\s*127\.0\.0\.1\s.*trimme\.test' -Quiet) { $appHost = "trimme.test" }
else {
    $admin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole(
        [Security.Principal.WindowsBuiltInRole]::Administrator)
    if ($admin) {
        Add-Content -Path $hostsFile -Value "127.0.0.1 trimme.test"; $appHost = "trimme.test"
        Write-Host "Added '127.0.0.1 trimme.test' to the hosts file."
    } else {
        Write-Host "Using http://localhost. To use http://trimme.test, run this script once in PowerShell as Administrator"
        Write-Host "(it adds '127.0.0.1 trimme.test' to the hosts file)."
    }
}

# 3. Containers
function Start-TrimmeContainer([string]$Name, [int]$ContainerPort, [int]$HostPort, [string[]]$RunArgs) {
    $running = docker ps --format "{{.Names}}" | Where-Object { $_ -eq $Name }
    $exists = docker ps -a --format "{{.Names}}" | Where-Object { $_ -eq $Name }
    if (-not $running -and $exists) {
        docker start $Name *> $null
        if ($LASTEXITCODE -ne 0) { docker rm -f $Name *> $null; $exists = $null }   # left over from a failed start
        else { $running = $true }
    }
    if (-not $running) {
        docker run -d --name $Name -p "$($HostPort):$ContainerPort" @RunArgs | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "could not start $Name" }
        return $HostPort
    }
    return [int]((docker port $Name $ContainerPort | Select-Object -First 1) -replace '.*:', '')
}

$pgPort = if ($env:TRIMME_PG_PORT) { [int]$env:TRIMME_PG_PORT } else { Get-FreePort 5432 }
$redisPort = if ($env:TRIMME_REDIS_PORT) { [int]$env:TRIMME_REDIS_PORT } else { Get-FreePort 6379 }
$pgPort = Start-TrimmeContainer $pg 5432 $pgPort @("-e", "POSTGRES_DB=urlshortener", "-e", "POSTGRES_USER=urlshortener",
    "-e", "POSTGRES_PASSWORD=dev", "-v", "trimme-pg-data:/var/lib/postgresql/data", "postgres:17")
$redisPort = Start-TrimmeContainer $redis 6379 $redisPort @("redis:8")
Write-Host "PostgreSQL on port $pgPort, Redis on port $redisPort."

Write-Host -NoNewline "Waiting for PostgreSQL"
$ready = $false
for ($i = 0; $i -lt 60; $i++) {
    docker exec $pg pg_isready -q -U urlshortener -d urlshortener *> $null
    if ($LASTEXITCODE -eq 0) { $ready = $true; break }
    Write-Host -NoNewline "."; Start-Sleep -Seconds 1
}
if (-not $ready) { throw "PostgreSQL did not start: docker logs $pg" }
Write-Host " ready."

# 4. Service
$appPort = if ($env:TRIMME_APP_PORT) { [int]$env:TRIMME_APP_PORT } else { Get-FreePort 8080 }
$env:SERVER_PORT = "$appPort"
$env:POSTGRES_PASSWORD = "dev"
$env:SPRING_DATASOURCE_URL = "jdbc:postgresql://localhost:$pgPort/urlshortener"
$env:SPRING_DATA_REDIS_PORT = "$redisPort"
$env:APP_ENVIRONMENT = "sandbox"
if (-not $env:APP_BASE_URL) { $env:APP_BASE_URL = "http://$($appHost):$appPort" }
if (-not $env:APP_SECURITY_BOOTSTRAP_CLIENT_KEY) { $env:APP_SECURITY_BOOTSTRAP_CLIENT_KEY = "tm_test_" + [guid]::NewGuid().ToString("N") }
if (-not $env:APP_ADMIN_EMAIL) { $env:APP_ADMIN_EMAIL = "admin@trimme.test" }
if (-not $env:APP_ADMIN_INITIAL_PASSWORD) { $env:APP_ADMIN_INITIAL_PASSWORD = "Init-" + [guid]::NewGuid().ToString("N").Substring(0, 12) }

New-Item -ItemType Directory -Force target | Out-Null
Write-Host "Starting the service on port $appPort (log: $logFile) ..."
$proc = Start-Process -FilePath "cmd.exe" -ArgumentList "/c", "mvnw.cmd -q spring-boot:run > `"$logFile`" 2>&1" `
    -WindowStyle Hidden -PassThru
$proc.Id | Set-Content $pidFile

$healthy = $false
for ($i = 0; $i -lt 180; $i++) {
    try { Invoke-WebRequest -UseBasicParsing "http://localhost:$appPort/actuator/health" -TimeoutSec 2 | Out-Null; $healthy = $true; break }
    catch {
        if ($proc.HasExited) { Get-Content $logFile -Tail 20; Remove-Item $pidFile; throw "the service stopped; see $logFile" }
        Start-Sleep -Seconds 1
    }
}
if (-not $healthy) { throw "the service did not become healthy in 3 minutes; see $logFile" }

# 5. Summary
Write-Host ""
Write-Host "  TrimMe is running."
Write-Host ""
Write-Host "  Portal:       $($env:APP_BASE_URL)/admin/login"
Write-Host "  API sandbox:  $($env:APP_BASE_URL)/swagger-ui.html"
Write-Host "  API key:      $($env:APP_SECURITY_BOOTSTRAP_CLIENT_KEY)"
Write-Host "  Admin:        $($env:APP_ADMIN_EMAIL) / $($env:APP_ADMIN_INITIAL_PASSWORD)"
Write-Host "                (this password works only on the very first start; afterwards use the one you chose)"
Write-Host ""
Write-Host "  Log:          Get-Content $logFile -Wait"
Write-Host "  Stop:         powershell -ExecutionPolicy Bypass -File scripts\stop-local.ps1"
Write-Host ""
