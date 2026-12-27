$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
$NeonEnvPath = Join-Path $RepoRoot '.env.neon'
$WorkerDir = Join-Path $RepoRoot 'execution-worker'

if (-not (Test-Path $NeonEnvPath)) {
    Write-Error "Missing $NeonEnvPath. Copy .env.neon.example to .env.neon and populate credentials before launching."
    exit 1
}

foreach ($rawLine in Get-Content -Path $NeonEnvPath -Encoding UTF8) {
    $line = $rawLine.Trim().TrimStart([char]0xFEFF)
    if (-not $line -or $line.StartsWith('#')) { continue }
    $idx = $line.IndexOf('=')
    if ($idx -lt 1) { continue }
    $key = $line.Substring(0, $idx).Trim()
    $val = $line.Substring($idx + 1).Trim()
    [Environment]::SetEnvironmentVariable($key, $val, 'Process')
}

if ([string]::IsNullOrWhiteSpace($env:WORKER_DB_PASSWORD)) {
    Write-Error "WORKER_DB_PASSWORD must be set in .env.neon."
    exit 1
}

if ([string]::IsNullOrWhiteSpace($env:WORKER_DB_JDBC_URL)) {
    if ([string]::IsNullOrWhiteSpace($env:DB_HOST)) {
        Write-Error "Either WORKER_DB_JDBC_URL or DB_HOST must be set in .env.neon."
        exit 1
    }
    $dbPort = if ($env:DB_PORT) { $env:DB_PORT } else { '5432' }
    $dbName = if ($env:DB_NAME) { $env:DB_NAME } else { 'neondb' }
    $sslMode = if ($env:DB_SSL_MODE) { $env:DB_SSL_MODE } else { 'require' }
    $env:WORKER_DB_JDBC_URL = "jdbc:postgresql://$($env:DB_HOST):${dbPort}/${dbName}?sslmode=${sslMode}"
} elseif ($env:WORKER_DB_JDBC_URL -notmatch 'sslmode=') {
    $sep = if ($env:WORKER_DB_JDBC_URL.Contains('?')) { '&' } else { '?' }
    $env:WORKER_DB_JDBC_URL = "$($env:WORKER_DB_JDBC_URL)${sep}sslmode=require"
}

if (-not $env:WORKER_DB_USERNAME) {
    $env:WORKER_DB_USERNAME = 'assessment_worker'
}

$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot'
$env:PATH = "$($env:JAVA_HOME)\bin;$($env:PATH)"
$env:WORKER_APPARMOR_MODE = 'WSL2_DEV_DISABLED'

$cpFile = Join-Path $WorkerDir 'target\runtime-classpath.txt'
$classesDir = Join-Path $WorkerDir 'target\classes'
if (-not (Test-Path $classesDir) -or -not (Test-Path $cpFile)) {
    Write-Error "Execution worker classes or runtime-classpath.txt missing under $WorkerDir."
    exit 1
}

$cp = "$classesDir;" + (Get-Content -Path $cpFile -Raw).Trim()
$javaExe = Join-Path $env:JAVA_HOME 'bin\java.exe'
Push-Location $WorkerDir
try {
    & $javaExe -cp $cp com.assessment.worker.ExecutionWorkerApplication
} finally {
    Pop-Location
}
