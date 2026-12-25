#requires -Version 7.2
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$runtimeFiles = @('config-server', 'eureka-server', 'customer', 'products', 'orders', 'details-order', 'oauth', 'gateway')
$targets = @($runtimeFiles | ForEach-Object { "runtime/$_.env" }) + 'infra/observability/.env'
$existing = @($targets | Where-Object { Test-Path -LiteralPath (Join-Path $repoRoot $_) })

if ($existing.Count -eq $targets.Count) {
    Write-Host 'Los nueve archivos .env ya existen. No se modificaron sus valores.'
    return
}
if ($existing.Count -gt 0) {
    throw 'Hay una configuracion local parcial. No se modifico ningun archivo. Completa los .env que faltan segun docs/LOCAL-DEVELOPMENT.md, conservando tus claves y contrasenas existentes.'
}

function New-LocalPassword {
    return 'Local!' + [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
}

$rsa = [Security.Cryptography.RSA]::Create(2048)
try {
    $publicKey = [Convert]::ToBase64String($rsa.ExportSubjectPublicKeyInfo())
    $privateKey = [Convert]::ToBase64String($rsa.ExportPkcs8PrivateKey())
} finally { $rsa.Dispose() }
$clientSecret = New-LocalPassword
$values = @{
    CUSTOMER_DB_USERNAME = 'customer_app'
    CUSTOMER_DB_PASSWORD = New-LocalPassword
    PRODUCTS_DB_USERNAME = 'products_app'
    PRODUCTS_DB_PASSWORD = New-LocalPassword
    ORDERS_DB_USERNAME = 'orders_app'
    ORDERS_DB_PASSWORD = New-LocalPassword
    DETAILS_ORDER_DB_USERNAME = 'details_order_app'
    DETAILS_ORDER_DB_PASSWORD = New-LocalPassword
    OAUTH_PUBLIC_KEY = $publicKey
    OAUTH_PRIVATE_KEY = $privateKey
    OAUTH_CLIENT_SECRET = $clientSecret
    GRAFANA_ADMIN_PASSWORD = New-LocalPassword
}

# Prepare and validate the complete plan before creating any credential file.
$plan = [ordered]@{}
foreach ($relative in $targets) {
    $source = Join-Path $repoRoot "$relative.example"
    if (-not (Test-Path -LiteralPath $source -PathType Leaf)) { throw "Falta la plantilla $relative.example." }
    $output = foreach ($line in Get-Content -LiteralPath $source -Encoding UTF8) {
        if ($line -match '^\s*([A-Z_][A-Z0-9_]*)\s*=(.*)$' -and $values.ContainsKey($Matches[1])) {
            $name = $Matches[1]
            "$name=$($values[$name])"
        } else { $line }
    }
    $content = ($output -join "`n") + "`n"
    if ($content -match 'REPLACE_') { throw "Queda un valor sin configurar en $relative.example." }
    $plan[$relative] = $content
}
foreach ($relative in $plan.Keys) {
    $destination = Join-Path $repoRoot $relative
    $null = New-Item -ItemType Directory -Force -Path (Split-Path -Parent $destination)
    # CreateNew also prevents overwriting a file created since the initial check.
    $stream = [IO.File]::Open($destination, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try {
        $bytes = [Text.UTF8Encoding]::new($false).GetBytes($plan[$relative])
        $stream.Write($bytes, 0, $bytes.Length)
    } finally { $stream.Dispose() }
}
Write-Host 'Inicializados ocho runtime/*.env y el .env de Grafana con credenciales locales nuevas.'
Write-Host 'Claves y contrasenas guardadas en los archivos ignorados por Git; no se muestran en consola.'
Write-Host 'Para iniciar el proyecto: .\scripts\Start-All.ps1'
