#Requires -Version 5.1
<#
.SYNOPSIS
    One-command Dolphin demo: build offline, boot the jar, run the walkthrough.

.DESCRIPTION
    1. Offline package (target jar), no external services required (offline profile).
    2. Start the jar on a demo port with logs in demo/demo-app.log.
    3. Wait for /actuator/health to report UP.
    4. Run demo/walkthrough.sh against the running instance (Git Bash required).
    5. Always stop the process on exit.

    This is a local portfolio demo. It does not call real cloud, MQ or vector
    services; the offline profile stubs ChatModel/EmbeddingModel.

.PARAMETER Port
    HTTP port for the demo instance. Default 39999 to avoid clashing with 8080.

.PARAMETER Root
    Repository root. Defaults to the parent of this script's directory.

.PARAMETER Mvn
    Maven executable. Defaults to Maven on PATH, then the IntelliJ bundled Maven.

.PARAMETER JavaHome
    JDK 21 home. Defaults to JAVA_HOME, then D:\Java\jdk-21.0.2.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File demo/run-demo.ps1

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File demo/run-demo.ps1 -Port 39999
#>
[CmdletBinding()]
param(
    [int]$Port = 39999,
    [string]$Root,
    [string]$Mvn,
    [string]$JavaHome
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if (-not $Root) {
    $Root = Split-Path -Parent $PSScriptRoot
}

if (-not $JavaHome) {
    if ($env:JAVA_HOME) { $JavaHome = $env:JAVA_HOME } else { $JavaHome = 'D:\Java\jdk-21.0.2' }
}
$java = Join-Path $JavaHome 'bin\java.exe'
if (-not (Test-Path $java)) {
    throw "java not found: $java (pass -JavaHome)"
}

if (-not $Mvn) {
    $cmd = Get-Command mvn -ErrorAction SilentlyContinue
    if ($cmd) {
        $Mvn = $cmd.Source
    } else {
        $Mvn = 'D:\APP\IntelliJ IDEA 2026.1.4\plugins\maven\lib\maven3\bin\mvn.cmd'
    }
}
if (-not (Test-Path $Mvn)) {
    throw "maven not found: $Mvn (pass -Mvn)"
}

$env:JAVA_HOME = $JavaHome
$log = Join-Path $Root 'demo\demo-app.log'
$base = "http://localhost:$Port"

Push-Location $Root
$process = $null
try {
    Write-Host "[demo] offline package..." -ForegroundColor Cyan
    & $Mvn -o -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw "maven package failed (exit $LASTEXITCODE)" }

    $jar = Get-ChildItem -Path (Join-Path $Root 'target') -Filter 'dolphin-*.jar' |
        Where-Object { $_.Name -notlike '*.original' } |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
    if (-not $jar) { throw "no target/dolphin-*.jar produced" }

    Write-Host "[demo] starting $($jar.Name) on $base (offline profile)" -ForegroundColor Cyan
    $argList = @(
        '-jar', $jar.FullName,
        '--spring.profiles.active=offline',
        "--server.port=$Port",
        '--logging.file.name=demo/demo-app.log'
    )
    $process = Start-Process -FilePath $java -ArgumentList $argList -PassThru -NoNewWindow

    $deadline = (Get-Date).AddSeconds(90)
    $up = $false
    while ((Get-Date) -lt $deadline) {
        Start-Sleep -Seconds 2
        try {
            # Actuator returns 503 when DOWN, 200 when UP; checking the status code
            # avoids relying on Content, which can be a byte array under PS 5.1.
            $health = Invoke-WebRequest -UseBasicParsing -Uri "$base/actuator/health" -TimeoutSec 3
            if ($health.StatusCode -eq 200) {
                $up = $true
                break
            }
        } catch {
            if ($process.HasExited) { break }
        }
    }
    if (-not $up) {
        throw "application did not become healthy in 90s; see $log"
    }
    Write-Host "[demo] health UP; running walkthrough" -ForegroundColor Green

    $env:BASE_URL = $base
    $bash = Get-Command bash -ErrorAction SilentlyContinue
    if (-not $bash) {
        Write-Host "[demo] bash not found; app is running at $base, press Ctrl+C to stop" -ForegroundColor Yellow
        Wait-Process -Id $process.Id
    } else {
        & $bash.Source (Join-Path $Root 'demo\walkthrough.sh')
        Write-Host "[demo] walkthrough finished (exit $LASTEXITCODE)" -ForegroundColor Green
    }
} finally {
    if ($process -and -not $process.HasExited) {
        Write-Host "[demo] stopping app (pid $($process.Id))" -ForegroundColor Cyan
        Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue
    }
    Pop-Location
}
