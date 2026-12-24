param(
    [switch]$Foreground
)

$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot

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

Import-EnvFile (Join-Path $RepoRoot '.env.stageb')
Import-EnvFile (Join-Path $RepoRoot '.env.local')

$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot'
$env:PATH = "$($env:JAVA_HOME)\bin;$($env:PATH)"
$env:SERVER_PORT = '8081'
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:FLYWAY_ENABLED = 'false'
$env:SPRING_FLYWAY_ENABLED = 'false'
$env:DB_HOST = '127.0.0.1'
$env:DB_PORT = '5433'
$env:DB_NAME = 'assessment_platform'
$env:DB_USERNAME = 'assessment_app'
if ($env:STAGE_B_APP_PASSWORD) { $env:DB_PASSWORD = $env:STAGE_B_APP_PASSWORD }
$env:DB_STUDENT_URL = 'jdbc:postgresql://127.0.0.1:5433/assessment_platform'
$env:DB_STUDENT_USERNAME = 'assessment_student'
if ($env:STAGE_B_STUDENT_PASSWORD) { $env:DB_STUDENT_PASSWORD = $env:STAGE_B_STUDENT_PASSWORD }
$env:DB_FACULTY_URL = 'jdbc:postgresql://127.0.0.1:5433/assessment_platform'
$env:DB_FACULTY_USERNAME = 'assessment_faculty'
if ($env:STAGE_B_FACULTY_PASSWORD) { $env:DB_FACULTY_PASSWORD = $env:STAGE_B_FACULTY_PASSWORD }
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
    Write-Output "Started LearnForge backend PID=$($proc.Id) on port $($env:SERVER_PORT)"
}
