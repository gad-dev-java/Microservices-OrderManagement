[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('config-server', 'eureka-server', 'msvc-customer', 'msvc-products',
        'msvc-orders', 'msvc-details-order', 'msvc-oauth', 'msvc-gateway')]
    [string]$Service,

    [string]$EnvFile
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$serviceDirectory = Join-Path $repoRoot $Service
$envName = $Service -replace '^msvc-', ''

if (-not $EnvFile) {
    $EnvFile = Join-Path $repoRoot "runtime/$envName.env"
}
if (-not (Test-Path -LiteralPath $EnvFile -PathType Leaf)) {
    throw "Falta $EnvFile. Copia la plantilla .env.example y completa sus valores."
}

# Read literal KEY=value pairs; never evaluate the contents as PowerShell code.
$settings = @{}
$lineNumber = 0
foreach ($line in Get-Content -LiteralPath $EnvFile -Encoding UTF8) {
    $lineNumber++
    if ($line -match '^\s*(#|$)') { continue }
    if ($line -notmatch '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
        throw "Formato no valido en $EnvFile, linea $lineNumber. Usa NOMBRE=valor."
    }
    $name = $Matches[1]
    $value = $Matches[2].Trim()
    if ($value.Length -ge 2 -and (
            ($value.StartsWith('"') -and $value.EndsWith('"')) -or
            ($value.StartsWith("'") -and $value.EndsWith("'")))) {
        $value = $value.Substring(1, $value.Length - 2)
    }
    if (-not $value -or $value -like 'REPLACE_*') {
        throw "Completa la variable $name en $EnvFile."
    }
    if ($settings.ContainsKey($name)) {
        throw "Variable duplicada: $name en $EnvFile."
    }
    $settings[$name] = $value
}

# Spring Boot launches Compose for dependencies during local development.
# An absolute path works regardless of the caller's current directory.
$composeFile = Join-Path $serviceDirectory 'compose.yaml'
if (Test-Path -LiteralPath $composeFile) {
    $settings['SPRING_DOCKER_COMPOSE_FILE'] = $composeFile
}

$previous = @{}
$exitCode = 0
try {
    foreach ($name in $settings.Keys) {
        $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        [Environment]::SetEnvironmentVariable($name, $settings[$name], 'Process')
    }
    Push-Location -LiteralPath $serviceDirectory
    try {
        Write-Host "Iniciando $Service con $EnvFile (valores ocultos)."
        & .\mvnw.cmd -B -ntp spring-boot:run
        $exitCode = $LASTEXITCODE
    }
    finally {
        Pop-Location
    }
}
finally {
    foreach ($name in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
    }
}
if ($exitCode -ne 0) {
    throw "El arranque de $Service termino con codigo $exitCode."
}
