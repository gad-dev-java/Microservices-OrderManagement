#Requires -Version 5.1
[CmdletBinding()]
param(
    [string]$RepoRoot = (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent),
    [string]$Endpoint,
    [string]$InstanceId,
    [Security.SecureString]$Token
)
$ErrorActionPreference = 'Stop'
$names = @('config-server','eureka-server','msvc-products','msvc-details-order',
    'msvc-customer','msvc-orders','msvc-oauth','msvc-gateway')
$azureDir = Join-Path $RepoRoot 'infra/azure'
if (-not (Test-Path -LiteralPath (Join-Path $azureDir 'template.json'))) {
    throw 'RepoRoot debe apuntar a Microservices-OrderManagement.'
}
if (-not $Endpoint) { $Endpoint = Read-Host 'Endpoint base OTLP de Grafana Cloud (https://...grafana.net/otlp)' }
$Endpoint = $Endpoint.Trim().TrimEnd('/')
$uri = $null
if (-not [Uri]::TryCreate($Endpoint, [UriKind]::Absolute, [ref]$uri) -or
    $uri.Scheme -ne 'https' -or -not $uri.Host.EndsWith('.grafana.net') -or
    $uri.AbsolutePath -ne '/otlp' -or $uri.Query -or $uri.Fragment -or $uri.UserInfo -or
    $uri.Port -ne 443) {
    throw 'Usa el endpoint HTTPS base de Grafana Cloud terminado en /otlp, sin /v1/metrics ni /v1/traces.'
}
if (-not $InstanceId) { $InstanceId = Read-Host 'Instance ID de la conexion OpenTelemetry (no el ID de Prometheus/Tempo)' }
$InstanceId = $InstanceId.Trim()
if ($InstanceId -notmatch '^\d+$') { throw 'El Instance ID de OTLP debe ser numerico.' }

# Validate all files before requesting credentials or writing anything.
$plans = @()
foreach ($name in $names) {
    $profilePath = Join-Path $RepoRoot "$name/src/main/resources/application-observability-cloud.yml"
    if (-not (Test-Path -LiteralPath $profilePath)) { throw "Falta el perfil cloud de $name. Copia primero los archivos del paquete." }
    $paramsPath = Join-Path $azureDir "params.$name.json"
    $secretPath = Join-Path $azureDir "secrets.$name.local.json"
    $doc = Get-Content -LiteralPath $paramsPath -Raw -Encoding UTF8 | ConvertFrom-Json
    if ($doc.parameters.name.value -ne $name -or @($doc.parameters.containers.value).Count -ne 1) {
        throw "Parametros inesperados en $name."
    }
    $secretDoc = $null
    if (Test-Path -LiteralPath $secretPath) {
        $secretDoc = Get-Content -LiteralPath $secretPath -Raw -Encoding UTF8 | ConvertFrom-Json
        if ($null -eq $secretDoc.parameters.secrets.value.arrayValue) { throw "Formato de secretos incorrecto en $name." }
    } elseif ($name -like 'msvc-*') {
        throw "Falta secrets.$name.local.json. No se reemplazaran tus credenciales de BD/Redis/OAuth."
    } else {
        $secretDoc = [pscustomobject]@{
            '$schema' = 'https://schema.management.azure.com/schemas/2019-04-01/deploymentParameters.json#'
            contentVersion = '1.0.0.0'
            parameters = @{ secrets = @{ value = @{ arrayValue = @() } } }
        }
    }
    $container = @($doc.parameters.containers.value)[0]
    $envNames = @($container.env | ForEach-Object { $_.name })
    if (@($envNames | Group-Object | Where-Object Count -gt 1).Count -gt 0) { throw "Variables duplicadas en $name." }
    $secretNames = @($secretDoc.parameters.secrets.value.arrayValue | ForEach-Object { $_.name })
    if (@($secretNames | Group-Object | Where-Object Count -gt 1).Count -gt 0) { throw "Secretos duplicados en $name." }
    foreach ($entry in $container.env) {
        if ($entry.secretRef -and $entry.secretRef -ne 'grafana-cloud-auth' -and $entry.secretRef -notin $secretNames) {
            throw "Hay una referencia a secreto sin valor en $name."
        }
    }
    $plans += [pscustomobject]@{ Name=$name; Document=$doc; ParamsPath=$paramsPath;
        SecretDocument=$secretDoc; SecretPath=$secretPath; Container=$container }
}

# The eight local secret files must stay ignored by Git.
$ignored = @(& git -C $RepoRoot check-ignore -- $(foreach ($name in $names) { "infra/azure/secrets.$name.local.json" }))
if ($LASTEXITCODE -ne 0 -or $ignored.Count -ne 8) {
    throw 'Primero agrega /infra/azure/secrets.*.local.json a .gitignore. Ningun secreto fue escrito.'
}
$tracked = @(& git -C $RepoRoot ls-files -- 'infra/azure/secrets.*.local.json')
if ($LASTEXITCODE -ne 0 -or $tracked.Count -gt 0) { throw 'Hay secretos locales versionados o no se pudo comprobar Git.' }

if (-not $Token) { $Token = Read-Host 'Token de Grafana Cloud con metrics:write y traces:write' -AsSecureString }
$pointer = [IntPtr]::Zero
$plainToken = $null; $header = $null; $bytes = $null
try {
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Token)
    $plainToken = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    if ([string]::IsNullOrWhiteSpace($plainToken) -or $plainToken -match '\s') { throw 'Token vacio o con espacios. Copia solamente el token.' }
    $bytes = [Text.Encoding]::UTF8.GetBytes("${InstanceId}:$plainToken")
    $header = 'Basic ' + [Convert]::ToBase64String($bytes)
    foreach ($plan in $plans) {
        $remove = @('SPRING_PROFILES_ACTIVE','GRAFANA_CLOUD_OTLP_ENDPOINT',
            'GRAFANA_CLOUD_AUTH_HEADER','OBSERVABILITY_ENVIRONMENT','MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE')
        $oldProfile = @($plan.Container.env | Where-Object name -eq 'SPRING_PROFILES_ACTIVE' | ForEach-Object { $_.value }) -join ','
        $profiles = @($oldProfile -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ -and $_ -notin @('observability-local','observability-cloud') })
        if ($plan.Name -eq 'config-server' -and 'git' -notin $profiles) { $profiles += 'git' }
        $profiles += 'observability-cloud'
        $plan.Container.env = @($plan.Container.env | Where-Object { $_.name -notin $remove }) + @(
            [pscustomobject]@{name='SPRING_PROFILES_ACTIVE'; value=($profiles -join ',')}
            [pscustomobject]@{name='GRAFANA_CLOUD_OTLP_ENDPOINT'; value=$Endpoint}
            [pscustomobject]@{name='GRAFANA_CLOUD_AUTH_HEADER'; secretRef='grafana-cloud-auth'}
            [pscustomobject]@{name='OBSERVABILITY_ENVIRONMENT'; value='azure'}
            [pscustomobject]@{name='MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE'; value='health,info'}
        )
        $plan.SecretDocument.parameters.secrets.value.arrayValue = @(
            $plan.SecretDocument.parameters.secrets.value.arrayValue | Where-Object name -ne 'grafana-cloud-auth'
        ) + @([pscustomobject]@{ name='grafana-cloud-auth'; value=$header })
    }
    foreach ($plan in $plans) {
        [IO.File]::WriteAllText($plan.SecretPath, ($plan.SecretDocument | ConvertTo-Json -Depth 50), [Text.UTF8Encoding]::new($false))
        [IO.File]::WriteAllText($plan.ParamsPath, ($plan.Document | ConvertTo-Json -Depth 50), [Text.UTF8Encoding]::new($false))
        Write-Host ("Preparado: {0} (credencial oculta)." -f $plan.Name)
    }
    Write-Host 'Solo se actualizaron archivos locales. No se llamo a Azure ni a Grafana Cloud.'
    Write-Host 'Publica primero las ocho imagenes con el perfil cloud; luego ejecuta Deploy-All.ps1.'
} finally {
    if ($pointer -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
    if ($bytes) { [Array]::Clear($bytes, 0, $bytes.Length) }
    $plainToken = $null; $header = $null; $Token = $null; $plans = $null
}
