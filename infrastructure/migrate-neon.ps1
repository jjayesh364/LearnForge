$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
$NeonEnvPath = Join-Path $RepoRoot '.env.neon'

if (-not (Test-Path $NeonEnvPath)) {
    Write-Error "Missing $NeonEnvPath. Copy .env.neon.example to .env.neon and populate credentials first."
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

if ([string]::IsNullOrWhiteSpace($env:DB_HOST) -or [string]::IsNullOrWhiteSpace($env:NEON_MIGRATOR_PASSWORD)) {
    Write-Error "DB_HOST and NEON_MIGRATOR_PASSWORD must be set in .env.neon."
    exit 1
}

$dbPort = if ($env:DB_PORT) { $env:DB_PORT } else { '5432' }
$dbName = if ($env:DB_NAME) { $env:DB_NAME } else { 'neondb' }
$migUser = if ($env:NEON_MIGRATOR_USERNAME) { $env:NEON_MIGRATOR_USERNAME } else { 'assessment_migrator' }

# Pass Flyway credentials strictly via process environment variables (never CLI args)
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot'
$env:PATH = "$($env:JAVA_HOME)\bin;$($env:PATH)"
$env:FLYWAY_URL = "jdbc:postgresql://$($env:DB_HOST):${dbPort}/${dbName}?sslmode=require"
$env:FLYWAY_USER = $migUser
$env:FLYWAY_PASSWORD = $env:NEON_MIGRATOR_PASSWORD

Write-Output "Running Flyway migrate against Neon host $($env:DB_HOST) as $migUser..."
& mvn.cmd -f (Join-Path $RepoRoot 'backend\pom.xml') flyway:migrate "-Dflyway.skip=false"
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}
