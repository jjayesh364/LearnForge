param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('start', 'stop')]
    [string]$Action,

    [Parameter(Mandatory = $true)]
    [string]$RootDir
)

$ErrorActionPreference = 'Stop'

$JavaHome = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot'
$JavaExe = Join-Path $JavaHome 'bin\java.exe'
$ComposeFile = Join-Path $RootDir 'infrastructure\docker-compose.yml'
$ComposeEnvFile = Join-Path $RootDir 'infrastructure\.env'
$BackendScript = Join-Path $RootDir 'infrastructure\start-backend-local.ps1'
$BackendJar = Join-Path $RootDir 'backend\target\assessment-platform-backend-0.1.0-SNAPSHOT.jar'
$WorkerDir = Join-Path $RootDir 'execution-worker'
$WorkerCpFile = Join-Path $WorkerDir 'target\runtime-classpath.txt'
$WorkerClassesDir = Join-Path $WorkerDir 'target\classes'
$FrontendDir = Join-Path $RootDir 'frontend'
$StateDir = Join-Path $env:LOCALAPPDATA 'LearnForge'
$StateFile = Join-Path $StateDir 'launcher-pids.json'
$PostgresContainer = 'assessment_platform_postgres'

function Write-Info([string]$msg) {
    Write-Host "[INFO] $msg" -ForegroundColor Cyan
}

function Write-Ok([string]$msg) {
    Write-Host "[OK]   $msg" -ForegroundColor Green
}

function Write-Skip([string]$msg) {
    Write-Host "[SKIP] $msg" -ForegroundColor Yellow
}

function Write-WarnMsg([string]$msg) {
    Write-Host "[WARN] $msg" -ForegroundColor Yellow
}

function Write-ErrMsg([string]$msg) {
    Write-Host "[ERR]  $msg" -ForegroundColor Red
}

function Test-HttpOk([string]$Url) {
    try {
        $resp = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
        return ([int]$resp.StatusCode -eq 200)
    } catch {
        return $false
    }
}

function Test-PortListening([int]$Port) {
    $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    return ($null -ne $conn)
}

function Get-WorkerProcesses {
    Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" -ErrorAction SilentlyContinue |
        Where-Object { $_.CommandLine -like '*com.assessment.worker.ExecutionWorkerApplication*' }
}

function Get-BackendProcesses {
    Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" -ErrorAction SilentlyContinue |
        Where-Object { $_.CommandLine -like '*assessment-platform-backend-0.1.0-SNAPSHOT.jar*' }
}

function Get-FrontendProcesses {
    Get-CimInstance Win32_Process -Filter "Name = 'node.exe'" -ErrorAction SilentlyContinue |
        Where-Object {
            $_.CommandLine -like '*learnforge-platform*frontend*vite*'
        }
}

function Save-LauncherState([hashtable]$State) {
    if (-not (Test-Path $StateDir)) {
        New-Item -ItemType Directory -Path $StateDir -Force | Out-Null
    }
    $State | ConvertTo-Json -Depth 4 | Set-Content -Path $StateFile -Encoding UTF8
}

function Load-LauncherState {
    if (-not (Test-Path $StateFile)) {
        return @{}
    }
    try {
        $raw = Get-Content -Path $StateFile -Raw -Encoding UTF8 | ConvertFrom-Json
        $map = @{}
        if ($raw) {
            foreach ($prop in $raw.PSObject.Properties) {
                $map[$prop.Name] = $prop.Value
            }
        }
        return $map
    } catch {
        return @{}
    }
}

function Stop-ProcessTree([int]$RootPid) {
    $children = Get-CimInstance Win32_Process -Filter "ParentProcessId = $RootPid" -ErrorAction SilentlyContinue
    foreach ($child in $children) {
        Stop-ProcessTree -RootPid $child.ProcessId
    }
    $proc = Get-Process -Id $RootPid -ErrorAction SilentlyContinue
    if ($proc) {
        try {
            if ($proc.MainWindowHandle -ne 0) {
                $null = $proc.CloseMainWindow()
                Start-Sleep -Milliseconds 400
            }
        } catch {
        }
        if (-not $proc.HasExited) {
            Stop-Process -Id $RootPid -Force -ErrorAction SilentlyContinue
        }
    }
}

function Start-LearnForge {
    Write-Host "============================================================" -ForegroundColor White
    Write-Host "  LearnForge Development Environment Startup" -ForegroundColor White
    Write-Host "============================================================" -ForegroundColor White

    # 1. Dependency checks
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        Write-ErrMsg "Docker CLI was not found on PATH. Install or start Docker Desktop."
        exit 1
    }
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $null = & cmd.exe /c "docker info >nul 2>&1"
    $dockerExit = $LASTEXITCODE
    $ErrorActionPreference = $prevEap
    if ($dockerExit -ne 0) {
        Write-ErrMsg "Docker Desktop is not running or not reachable. Start Docker Desktop and retry."
        exit 1
    }
    Write-Ok "Docker Engine is reachable."

    if (-not (Test-Path $JavaExe)) {
        Write-ErrMsg "Java 21 not found at $JavaExe"
        exit 1
    }
    if (-not (Test-Path $BackendScript)) {
        Write-ErrMsg "Backend startup script not found: $BackendScript"
        exit 1
    }
    if (-not (Test-Path $BackendJar)) {
        Write-ErrMsg "Backend JAR not found: $BackendJar. Build with 'mvn.cmd -f backend/pom.xml package -DskipTests'."
        exit 1
    }
    if (-not (Test-Path $WorkerClassesDir) -or -not (Test-Path $WorkerCpFile)) {
        Write-ErrMsg "Execution worker classes or runtime-classpath.txt missing under $WorkerDir."
        exit 1
    }

    $nodeDir = $null
    $npmExe = $null
    $npmCmdInfo = Get-Command npm.cmd -ErrorAction SilentlyContinue
    if ($npmCmdInfo -and (Test-Path $npmCmdInfo.Source)) {
        $npmExe = $npmCmdInfo.Source
    } else {
        $npmAnyInfo = Get-Command npm -ErrorAction SilentlyContinue
        if ($npmAnyInfo -and $npmAnyInfo.Source -and ($npmAnyInfo.Source -match '\.(cmd|exe)$') -and (Test-Path $npmAnyInfo.Source)) {
            $npmExe = $npmAnyInfo.Source
        }
    }
    if (-not $npmExe) {
        $candidateDirs = @(
            (Join-Path $env:LOCALAPPDATA 'Author Software\nvm\.nodejs'),
            'C:\Program Files\nodejs',
            'C:\Program Files (x86)\nodejs',
            $env:NVM_SYMLINK,
            (Join-Path $env:LOCALAPPDATA 'Programs\nodejs')
        ) | Where-Object { $_ -and (Test-Path $_) }
        foreach ($dir in $candidateDirs) {
            foreach ($name in @('npm.cmd', 'npm.exe')) {
                $candidate = Join-Path $dir $name
                if (Test-Path $candidate) {
                    $npmExe = $candidate
                    break
                }
            }
            if ($npmExe) { break }
        }
    }
    if (-not $npmExe) {
        Write-ErrMsg "Node.js / npm was not found on PATH or in standard Node installation directories. Ensure Node.js and npm are installed and retry."
        exit 1
    }
    $nodeDir = Split-Path -Parent $npmExe
    $nodeExeCandidate = Join-Path $nodeDir 'node.exe'
    if (-not (Test-Path $nodeExeCandidate) -and -not (Get-Command node -ErrorAction SilentlyContinue)) {
        Write-ErrMsg "node.exe was not found alongside '$npmExe' or on PATH. Verify your Node.js installation and retry."
        exit 1
    }
    Write-Ok "Node.js / npm found at '$npmExe'."

    if (-not (Test-Path (Join-Path $FrontendDir 'node_modules'))) {
        Write-ErrMsg "Frontend dependencies missing (frontend\node_modules not found). Run 'npm --prefix frontend install'."
        exit 1
    }

    # 2. PostgreSQL on port 5433 (never touch port 5434)
    Write-Info "Checking PostgreSQL container '$PostgresContainer' (port 5433)..."
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $running = (& docker inspect -f "{{.State.Running}}" $PostgresContainer 2>$null)
    $inspectExit = $LASTEXITCODE
    $ErrorActionPreference = $prevEap
    if ($inspectExit -eq 0 -and $running -eq 'true') {
        Write-Skip "PostgreSQL container '$PostgresContainer' is already running."
    } else {
        Write-Info "Starting PostgreSQL container '$PostgresContainer' via infrastructure/docker-compose.yml..."
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        & docker compose -f $ComposeFile --env-file $ComposeEnvFile up -d postgres
        $composeExit = $LASTEXITCODE
        $ErrorActionPreference = $prevEap
        if ($composeExit -ne 0) {
            Write-ErrMsg "Failed to start PostgreSQL container '$PostgresContainer'."
            exit 1
        }
    }

    Write-Info "Waiting for PostgreSQL readiness on port 5433..."
    $dbReady = $false
    for ($i = 0; $i -lt 45; $i++) {
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        $health = (& docker inspect -f "{{.State.Health.Status}}" $PostgresContainer 2>$null)
        $ErrorActionPreference = $prevEap
        if ($health -eq 'healthy') {
            $dbReady = $true
            break
        }
        Start-Sleep -Seconds 1
    }
    if (-not $dbReady) {
        Write-ErrMsg "PostgreSQL container '$PostgresContainer' did not become healthy within 45 seconds."
        exit 1
    }
    Write-Ok "PostgreSQL (port 5433) is healthy."

    $state = Load-LauncherState

    # 3. Spring Boot Backend (port 8081)
    if (Test-PortListening 8081) {
        Write-Skip "Spring Boot backend is already listening on port 8081."
    } else {
        Write-Info "Opening PowerShell terminal for Spring Boot backend (port 8081)..."
        $backendCmd = "`$Host.UI.RawUI.WindowTitle = 'LearnForge Backend (8081)'; & '$BackendScript' -Foreground"
        $proc = Start-Process -FilePath 'powershell.exe' -ArgumentList @('-NoExit', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', $backendCmd) -WorkingDirectory $RootDir -PassThru
        $state['backendTerminalPid'] = $proc.Id
    }

    # 4. Execution Worker
    $existingWorkers = @(Get-WorkerProcesses)
    if ($existingWorkers.Count -gt 0) {
        Write-Skip "Execution worker is already running (PID=$($existingWorkers[0].ProcessId))."
    } else {
        Write-Info "Opening PowerShell terminal for Java 21 Execution Worker..."
        $workerCmd = @"
`$Host.UI.RawUI.WindowTitle = 'LearnForge Execution Worker'
`$ErrorActionPreference = 'Stop'
`$env:JAVA_HOME = '$JavaHome'
`$env:PATH = "`$(`$env:JAVA_HOME)\bin;`$(`$env:PATH)"
foreach (`$rawLine in Get-Content -Path '$RootDir\.env.stageb' -Encoding UTF8) {
    `$line = `$rawLine.Trim().TrimStart([char]0xFEFF)
    if (-not `$line -or `$line.StartsWith('#')) { continue }
    `$idx = `$line.IndexOf('=')
    if (`$idx -lt 1) { continue }
    `$k = `$line.Substring(0, `$idx).Trim()
    `$v = `$line.Substring(`$idx + 1).Trim()
    [Environment]::SetEnvironmentVariable(`$k, `$v, 'Process')
}
`$env:DB_HOST = '127.0.0.1'
`$env:DB_PORT = '5433'
`$env:DB_NAME = 'assessment_platform'
`$env:WORKER_DB_USERNAME = 'assessment_worker'
if (`$env:STAGE_B_WORKER_PASSWORD) { `$env:WORKER_DB_PASSWORD = `$env:STAGE_B_WORKER_PASSWORD }
`$env:WORKER_APPARMOR_MODE = 'WSL2_DEV_DISABLED'
Set-Location '$WorkerDir'
`$cp = 'target\classes;' + (Get-Content -Path 'target\runtime-classpath.txt' -Raw).Trim()
& '$JavaExe' -cp `$cp com.assessment.worker.ExecutionWorkerApplication
"@
        $encodedWorker = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($workerCmd))
        $proc = Start-Process -FilePath 'powershell.exe' -ArgumentList @('-NoExit', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-EncodedCommand', $encodedWorker) -WorkingDirectory $WorkerDir -PassThru
        $state['workerTerminalPid'] = $proc.Id
    }

    # 5. React / Vite Frontend (port 5173)
    if (Test-PortListening 5173) {
        Write-Skip "React/Vite frontend is already listening on port 5173."
    } else {
        Write-Info "Opening PowerShell terminal for React/Vite frontend (port 5173)..."
        $frontendCmd = @"
`$Host.UI.RawUI.WindowTitle = 'LearnForge Frontend (5173)'
`$env:PATH = "$nodeDir;`$env:PATH"
Set-Location '$FrontendDir'
& '$npmExe' run dev -- --host 127.0.0.1 --port 5173
"@
        $encodedFrontend = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($frontendCmd))
        $proc = Start-Process -FilePath 'powershell.exe' -ArgumentList @('-NoExit', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-EncodedCommand', $encodedFrontend) -WorkingDirectory $FrontendDir -PassThru
        $state['frontendTerminalPid'] = $proc.Id
    }

    Save-LauncherState $state

    # 6. Wait for service readiness & report status
    Write-Info "Verifying service availability..."
    $backendUp = $false
    for ($i = 0; $i -lt 45; $i++) {
        if (Test-HttpOk 'http://127.0.0.1:8081/actuator/health') {
            $backendUp = $true
            break
        }
        Start-Sleep -Seconds 1
    }

    $frontendUp = $false
    for ($i = 0; $i -lt 20; $i++) {
        if (Test-HttpOk 'http://127.0.0.1:5173') {
            $frontendUp = $true
            break
        }
        Start-Sleep -Seconds 1
    }

    $workerUp = (@(Get-WorkerProcesses).Count -gt 0)

    Write-Host ""
    Write-Host "---------------- LearnForge Service Status ----------------" -ForegroundColor White
    Write-Ok "PostgreSQL (5433):       HEALTHY"
    if ($backendUp) { Write-Ok "Backend (8081):          UP (http://127.0.0.1:8081/actuator/health)" } else { Write-WarnMsg "Backend (8081):          STARTING (check Backend terminal)" }
    if ($workerUp)  { Write-Ok "Execution Worker:        RUNNING" } else { Write-WarnMsg "Execution Worker:        NOT DETECTED (check Worker terminal)" }
    if ($frontendUp){ Write-Ok "Frontend (5173):         UP (http://127.0.0.1:5173)" } else { Write-WarnMsg "Frontend (5173):         STARTING (check Frontend terminal)" }
    Write-Host "-----------------------------------------------------------" -ForegroundColor White
}

function Stop-LearnForge {
    Write-Host "============================================================" -ForegroundColor White
    Write-Host "  LearnForge Graceful Shutdown" -ForegroundColor White
    Write-Host "============================================================" -ForegroundColor White
    Write-Info "Stopping only LearnForge frontend, backend, and execution-worker processes..."
    Write-Info "PostgreSQL containers, port 5434, and unrelated Java/Node processes will NOT be touched."

    $state = Load-LauncherState
    $stoppedAny = $false

    foreach ($key in @('frontendTerminalPid', 'backendTerminalPid', 'workerTerminalPid')) {
        if ($state.ContainsKey($key) -and $state[$key]) {
            $termPid = [int]$state[$key]
            $proc = Get-CimInstance Win32_Process -Filter "ProcessId = $termPid" -ErrorAction SilentlyContinue
            if ($proc -and $proc.Name -eq 'powershell.exe' -and (
                $proc.CommandLine -like '*LearnForge*' -or
                $proc.CommandLine -like '*start-backend-local*' -or
                $proc.CommandLine -like '*5173*' -or
                $proc.CommandLine -like '*EncodedCommand*'
            )) {
                Write-Info "Stopping launcher terminal $key (PID=$termPid)..."
                Stop-ProcessTree -RootPid $termPid
                $stoppedAny = $true
            }
        }
    }

    foreach ($p in @(Get-FrontendProcesses)) {
        Write-Info "Stopping LearnForge Vite frontend (PID=$($p.ProcessId))..."
        Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue
        $stoppedAny = $true
    }
    foreach ($p in @(Get-BackendProcesses)) {
        Write-Info "Stopping LearnForge backend (PID=$($p.ProcessId))..."
        Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue
        $stoppedAny = $true
    }
    foreach ($p in @(Get-WorkerProcesses)) {
        Write-Info "Stopping LearnForge execution worker (PID=$($p.ProcessId))..."
        Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue
        $stoppedAny = $true
    }

    if (Test-Path $StateFile) {
        Remove-Item -Path $StateFile -Force -ErrorAction SilentlyContinue
    }

    if ($stoppedAny) {
        Write-Ok "LearnForge frontend, backend, and execution worker processes have been stopped."
    } else {
        Write-Skip "No running LearnForge frontend, backend, or execution worker processes were found."
    }
}

if ($Action -eq 'start') {
    Start-LearnForge
} else {
    Stop-LearnForge
}
