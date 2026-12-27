param(
    [switch]$Foreground
)

$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
$NeonEnvPath = Join-Path $RepoRoot '.env.neon'
$LocalEnvPath = Join-Path $RepoRoot '.env.local'

if (-not (Test-Path $NeonEnvPath)) {
    Write-Error "Missing $NeonEnvPath. Copy .env.neon.example to .env.neon and populate credentials before launching."
    exit 1
}

function Import-EnvFile {
    param([string]$Path)
    if (-not (Test-Path $Path)) { return }
    foreach ($rawLine in Get-Content -Path $Path -Encoding UTF8) {
        $line = $rawLine.Trim().TrimStart([char]0xFEFF)
        if (-not $line -or $line.StartsWith('#')) { continue }
        $idx = $line.IndexOf('=')
        if ($idx -lt 1) { continue }
        $key = $line.Substring(0, $idx).Trim()
        $val = $line.Substring($idx + 1).Trim()
        [Environment]::SetEnvironmentVariable($key, $val, 'Process')
    }
}

# Load optional local non-DB settings (e.g. Gemini/SMTP), then override DB settings from .env.neon
Import-EnvFile $LocalEnvPath
Import-EnvFile $NeonEnvPath

$requiredVars = @('DB_HOST', 'DB_NAME', 'DB_PASSWORD', 'DB_FACULTY_PASSWORD', 'DB_STUDENT_PASSWORD', 'DB_ASSERTION_HMAC_KEY_1')
foreach ($v in $requiredVars) {
    $val = [Environment]::GetEnvironmentVariable($v, 'Process')
    if ([string]::IsNullOrWhiteSpace($val)) {
        Write-Error "Required variable '$v' is missing or empty in .env.neon."
        exit 1
    }
}

$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot'
$env:PATH = "$($env:JAVA_HOME)\bin;$($env:PATH)"
$env:SERVER_PORT = '8081'
$env:SPRING_PROFILES_ACTIVE = 'neon'
$env:FLYWAY_ENABLED = 'false'
$env:SPRING_FLYWAY_ENABLED = 'false'
$env:DB_TRIPLE_POOL_ENABLED = 'true'
$env:DB_ASSERTION_ENABLED = 'true'

$JarPath = Join-Path $RepoRoot 'backend\target\assessment-platform-backend-0.1.0-SNAPSHOT.jar'
$JavaExe = Join-Path $env:JAVA_HOME 'bin\java.exe'

if ($Foreground) {
    Push-Location $RepoRoot
    try {
        & $JavaExe -jar $JarPath
    } finally {
        Pop-Location
    }
} else {
    $proc = Start-Process -FilePath $JavaExe -ArgumentList @('-jar', $JarPath) -WorkingDirectory $RepoRoot -PassThru -WindowStyle Hidden
    Write-Output "Started LearnForge backend (Neon profile) PID=$($proc.Id) on port $($env:SERVER_PORT)"
}
