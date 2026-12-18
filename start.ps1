<#
.SYNOPSIS
    Starts CabinetCare for development: containers, backend and frontend, then the browser.
.EXAMPLE
    .\start.ps1          start everything
    .\start.ps1 -Seed    start everything and load the demo data
    .\start.ps1 -Stop    stop everything (the database is kept)
#>
[CmdletBinding(DefaultParameterSetName = 'Start')]
param(
    [Parameter(ParameterSetName = 'Start')][switch]$Seed,
    [Parameter(ParameterSetName = 'Stop')][switch]$Stop,
    # Internal: what this script runs inside each window it opens.
    [Parameter(ParameterSetName = 'Window', DontShow)][ValidateSet('backend', 'frontend')][string]$Window
)

# ASCII only: Windows PowerShell 5.1 reads a script without BOM in the ANSI code page.
$ProgressPreference = 'SilentlyContinue'
$backend = Join-Path $PSScriptRoot 'backend'
$frontend = Join-Path $PSScriptRoot 'frontend'
$healthUrl = 'http://localhost:8080/actuator/health'
$appUrl = 'http://localhost:5173'
$compose = @('compose', '-f', "$backend\docker-compose.dev.yml", '--env-file', "$backend\.env")

# A click in a classic console starts a text selection ("QuickEdit"), which blocks the program at its next output line.
function Disable-QuickEdit {
    if (-not ('CabinetCare.Console' -as [type])) {
        Add-Type -Namespace CabinetCare -Name Console -MemberDefinition @'
[DllImport("kernel32.dll")] public static extern IntPtr GetStdHandle(int id);
[DllImport("kernel32.dll")] public static extern bool GetConsoleMode(IntPtr handle, out uint mode);
[DllImport("kernel32.dll")] public static extern bool SetConsoleMode(IntPtr handle, uint mode);
'@
    }
    $stdin = [CabinetCare.Console]::GetStdHandle(-10)
    $mode = [uint32]0
    if (-not [CabinetCare.Console]::GetConsoleMode($stdin, [ref]$mode)) { return }   # no real console
    # 0x80 = ENABLE_EXTENDED_FLAGS (required to change it), 0x40 = ENABLE_QUICK_EDIT_MODE
    [void][CabinetCare.Console]::SetConsoleMode($stdin, ($mode -bor 0x80) -band (-bnot 0x40))
}

if ($Window) {
    $Host.UI.RawUI.WindowTitle = "CabinetCare $Window"
    Disable-QuickEdit
    if ($Window -eq 'backend') {
        Set-Location $backend
        & ..\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=dev,local'
    } else {
        Set-Location $frontend
        # First start, or the dependencies changed since the last install (git pull).
        $installed = Get-Item node_modules\.package-lock.json -Force -ErrorAction SilentlyContinue
        $ready = $installed -and $installed.LastWriteTime -ge (Get-Item package-lock.json).LastWriteTime
        if (-not $ready) { & npm.cmd ci; $ready = $LASTEXITCODE -eq 0 }
        # Same as "npm run dev", but npm would rename the window.
        if ($ready) { & node node_modules\vite\bin\vite.js }
    }
    Write-Host "`nThe $Window has stopped. The reason is above." -ForegroundColor Yellow
    [void](Read-Host 'Press Enter to close this window')
    exit
}

function Stop-WithMessage([string[]]$lines) {
    $lines | ForEach-Object { Write-Host $_ -ForegroundColor Red }
    exit 1
}

# The window this script (of this folder) opened for a service, if it is still there.
function Get-ServiceWindow([string]$name) {
    Get-CimInstance Win32_Process -Filter "Name = 'powershell.exe'" | Where-Object {
        $_.CommandLine -and $_.CommandLine.IndexOf("`"$PSCommandPath`" -Window $name", [StringComparison]::OrdinalIgnoreCase) -ge 0
    } | Select-Object -First 1
}

# Once its program has ended, only the console host remains under a window.
function Test-WindowBusy($w) {
    [bool](Get-CimInstance Win32_Process -Filter "ParentProcessId = $($w.ProcessId)" | Where-Object Name -ne 'conhost.exe')
}

function Get-PortOwner([int]$port) {
    $c = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($c) { Get-Process -Id $c.OwningProcess -ErrorAction SilentlyContinue }
}

function Test-Docker {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { return $false }
    docker info *> $null
    return $LASTEXITCODE -eq 0
}

if ($Stop) {
    foreach ($name in 'frontend', 'backend') {
        $w = Get-ServiceWindow $name
        if ($w) { taskkill /T /F /PID $w.ProcessId *> $null; Write-Host "The $name is stopped." }
        else { Write-Host "The $name was not running." }
    }
    Start-Sleep -Seconds 1
    foreach ($port in 8080, 5173) {
        $owner = Get-PortOwner $port
        if ($owner) { Write-Host "Port $port is still used by $($owner.ProcessName) (PID $($owner.Id)): not started by this script, left alone." -ForegroundColor Yellow }
    }
    if (-not (Test-Docker)) { Write-Host 'Docker is not running: no container to stop.'; exit 0 }
    docker @compose stop
    if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'The containers could not be stopped (see above).' }
    Write-Host 'Everything is stopped. The database is kept.' -ForegroundColor Green
    exit 0
}

# ---------------------------------------------------------------- 1. checks: everything missing is named at once
$missing = @()
foreach ($tool in @('java', 'JDK 25'), @('npm.cmd', 'Node.js 22 or later')) {
    if (-not (Get-Command $tool[0] -ErrorAction SilentlyContinue)) { $missing += "$($tool[1]) is not installed (or not in the PATH)." }
}
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { $missing += 'Docker Desktop is not installed.' }
elseif (-not (Test-Docker)) { $missing += 'Docker is not running: start Docker Desktop and wait until it says "running".' }
if (-not (Test-Path "$backend\.env")) {
    $missing += 'backend\.env is missing: copy backend\.env.example to it and fill in the four passwords (README, "First run").'
}
$local = "$backend\config\application-local.yml"
if (-not (Test-Path $local)) {
    $missing += 'backend\config\application-local.yml is missing: copy application-local.example.yml to it and fill it in (README, "First run").'
} else {
    $todo = @(Select-String -Path $local -Pattern '^[^#]*CHANGE_ME')
    if ($todo) { $missing += "backend\config\application-local.yml still has CHANGE_ME values, line(s) $($todo.LineNumber -join ', ')." }
}
if ($missing) { Stop-WithMessage (@('CabinetCare cannot start:') + ($missing | ForEach-Object { "  - $_" })) }

$services = [ordered]@{ backend = 8080; frontend = 5173 }
$running = @{}
foreach ($name in $services.Keys) {
    $running[$name] = Get-ServiceWindow $name
    if ($running[$name] -and -not (Test-WindowBusy $running[$name])) {   # left open by a failed start
        taskkill /T /F /PID $running[$name].ProcessId *> $null
        $running[$name] = $null
    }
    $owner = Get-PortOwner $services[$name]
    if ($owner -and -not $running[$name]) {
        Stop-WithMessage "Port $($services[$name]) is used by $($owner.ProcessName) (PID $($owner.Id)), not started by this script. Stop it, then try again."
    }
}

# ---------------------------------------------------------------- 2. containers, then one window per service
Write-Host 'Starting PostgreSQL and Mailpit...'
docker @compose up -d --wait
if ($LASTEXITCODE -ne 0) {
    Stop-WithMessage 'The containers did not start (see above). "port is already allocated": another project uses it, stop that one first.'
}

foreach ($name in $services.Keys) {
    if ($running[$name]) { Write-Host "The $name window is already open."; continue }
    Write-Host "Starting the $name in its own window..."
    $p = Start-Process powershell.exe -PassThru -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`" -Window $name"
    $running[$name] = [pscustomobject]@{ ProcessId = $p.Id }
}

# ---------------------------------------------------------------- 3. wait until both answer
function Wait-Service([string]$name, [string]$url) {
    Write-Host "Waiting for the $name ($url)..."
    $start = Get-Date
    # The first start downloads Maven and the dependencies.
    while (((Get-Date) - $start).TotalMinutes -lt 15) {
        try { if ((Invoke-WebRequest $url -UseBasicParsing -TimeoutSec 3).StatusCode -eq 200) { return } } catch { }
        if (-not (Test-WindowBusy $running[$name]) -and ((Get-Date) - $start).TotalSeconds -gt 10) {
            Stop-WithMessage "The $name stopped before it was ready: the reason is in its window (README, `"If it does not start`")."
        }
        Start-Sleep -Seconds 1
    }
    Stop-WithMessage "The $name does not answer after 15 minutes: look at its window."
}
Wait-Service 'backend' $healthUrl
Wait-Service 'frontend' $appUrl

# ---------------------------------------------------------------- 4. demo data (the tables exist once the backend has started)
if ($Seed) {
    $psql = 'psql -q -tA -v ON_ERROR_STOP=1 -v confirm_dev=yes -U $POSTGRES_USER -d $POSTGRES_DB'
    $loaded = "SELECT count(*) FROM users WHERE email = 'admin@demo.cabinet.invalid'" | docker @compose exec -T postgres sh -c $psql
    if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'The demo data could not be loaded: the database does not answer (see above).' }
    if ($loaded -eq '1') { Write-Host 'The demo data was already loaded (README, "Demo accounts", to load it again).' }
    else {
        Write-Host 'Loading the demo data...'
        # Medical texts are encrypted with the key of application-local.yml, so they are written here and not stored in Git.
        $sql = Join-Path $env:TEMP 'cabinetcare-demo.sql'
        & node "$backend\docker\demo\demo-data.mjs" $local "$backend\storage\documents" $sql
        if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'The demo data could not be prepared (see above).' }
        docker @compose cp "$backend\docker\demo\seed-demo.sql" postgres:/tmp/seed-demo.sql *> $null
        docker @compose cp $sql postgres:/tmp/demo-data.sql *> $null
        Remove-Item $sql
        $out = docker @compose exec -T postgres sh -c "$psql -f /tmp/demo-data.sql" 2>&1 | ForEach-Object { "$_" }
        if ($LASTEXITCODE -eq 0) { Write-Host 'Demo data loaded.' }
        elseif ($out -match 'demo data is already present') {
            Write-Host 'An older version of the demo data is there: remove it, then run this again (README, "Demo accounts").' -ForegroundColor Yellow
        }
        else { Stop-WithMessage (@('The demo data could not be loaded:') + $out) }
    }
}

Start-Process $appUrl
Write-Host "CabinetCare is ready: $appUrl" -ForegroundColor Green
Write-Host 'E-mails: http://localhost:8025   API: http://localhost:8080/swagger-ui.html   Stop: .\start.ps1 -Stop'
