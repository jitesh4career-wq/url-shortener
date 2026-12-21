# Stops TrimMe started with scripts\start-local.ps1 (Windows PowerShell).
#   powershell -ExecutionPolicy Bypass -File scripts\stop-local.ps1            stop the service and containers (data kept)
#   powershell -ExecutionPolicy Bypass -File scripts\stop-local.ps1 -Purge     also delete containers and database volume (asks first)
param([switch]$Purge)
Set-Location (Join-Path $PSScriptRoot "..")
$pidFile = "target\local-run.pid"

if ((Test-Path $pidFile) -and (Get-Process -Id (Get-Content $pidFile) -ErrorAction SilentlyContinue)) {
    taskkill /T /F /PID (Get-Content $pidFile) *> $null      # /T: also the Java process Maven started
    Write-Host "Service stopped."
} else { Write-Host "Service is not running." }
Remove-Item $pidFile -ErrorAction SilentlyContinue

if (Get-Command docker -ErrorAction SilentlyContinue) {
    docker stop trimme-pg trimme-redis *> $null
    if ($LASTEXITCODE -eq 0) { Write-Host "Containers stopped (data kept)." }
    if ($Purge) {
        $answer = Read-Host "Delete the containers and ALL local TrimMe data (volume trimme-pg-data)? This cannot be undone. [y/N]"
        if ($answer -match '^[Yy]') {
            docker rm -f trimme-pg trimme-redis *> $null
            docker volume rm trimme-pg-data *> $null
            Write-Host "Containers and data deleted."
        }
    }
}
