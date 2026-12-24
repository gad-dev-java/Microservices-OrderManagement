#Requires -Version 5.1
[CmdletBinding()]
param(
    [switch]$ValidateOnly,
    [switch]$StartOnly,
    [hashtable]$ImageOverrides = @{},
    [string]$PostgresDriver,
    [ValidateRange(1, 30)][int]$VerificationAttempts = 12,
    [ValidateRange(1, 30)][int]$VerificationIntervalSeconds = 10
)
$ErrorActionPreference = 'Stop'
$subscriptionId = '26da635b-edaa-447e-a63c-444542093251'
$resourceGroup = 'rg-order-management'
$environmentName = 'managedEnvironment-rgordermanagement-b791'
$postgresServer = 'db-order-management'
$apiVersion = '2026-07-01'
$order = @('config-server','eureka-server','msvc-products','msvc-details-order',
    'msvc-customer','msvc-orders','msvc-oauth','msvc-gateway')
$databases = @{
    'msvc-products' = @('PRODUCTS','msvc-products','products_app')
    'msvc-details-order' = @('DETAILS_ORDER','msvc-details-order','details_order_app')
    'msvc-customer' = @('CUSTOMER','msvc-customers','customer_app')
    'msvc-orders' = @('ORDERS','msvc-orders','orders_app')
}
$ports = @(8888,8761,18031,18034,18032,18033,9100,8080)
$script:redactions = @()
$script:plans = @{}
$runtimeFiles = @()
$results = @()
$runId = [Guid]::NewGuid().ToString('N')

function Protect-Text([string]$Text) {
    foreach ($secret in $script:redactions) {
        if ($secret) { $Text = $Text.Replace($secret, '[REDACTED]') }
    }
    return $Text
}
function Invoke-AzureText([string[]]$Arguments) {
    $ErrorActionPreference = 'Continue'
    $PSNativeCommandUseErrorActionPreference = $false
    $lines = @(& az @Arguments --subscription $subscriptionId --only-show-errors 2>&1)
    $code = $LASTEXITCODE
    $text = ($lines | ForEach-Object { $_.ToString() }) -join "`n"
    if ($code -ne 0) { throw (Protect-Text $text) }
    return $text
}
function Invoke-AzureJson([string[]]$Arguments) {
    $text = Invoke-AzureText ($Arguments + @('--output','json'))
    try { return ($text | ConvertFrom-Json) }
    catch { throw 'Azure CLI no devolvio JSON valido; no se muestran valores de la respuesta.' }
}
function Set-EnvironmentValue($Container, [string]$Name, [string]$Value) {
    $entries = @($Container.env | Where-Object name -eq $Name)
    if ($entries.Count -gt 1) { throw "Variable duplicada: $Name" }
    if ($entries.Count -eq 1) {
        if ($entries[0].secretRef) { throw "No se puede sustituir el secreto $Name por texto." }
        $entries[0] | Add-Member -NotePropertyName value -NotePropertyValue $Value -Force
    } else {
        $Container.env = @($Container.env) + [pscustomobject]@{ name=$Name; value=$Value }
    }
}
function Assert-VersionedImage([string]$Name, [string]$Image) {
    $repository = 'kayron987/' + $Name
    $prefix = '^(?:docker\.io/)?' + [regex]::Escape($repository)
    $version = '(?::(?:sha-[0-9a-f]{40}|[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z_.-]+)?)|@sha256:[0-9a-f]{64})$'
    if ([string]::IsNullOrWhiteSpace($Image) -or $Image -cnotmatch ($prefix + $version)) {
        throw "$Name no tiene una imagen versionada valida. Usa su CD o -ImageOverrides con una etiqueta sha-<40 caracteres>, una version como 1.0.0 o un digest sha256; latest no se despliega."
    }
    if ($Image.StartsWith('docker.io/')) { return $Image }
    return ('docker.io/' + $Image)
}
function Select-ServiceImage([string]$Name, $App, $Parameters) {
    if ($ImageOverrides.ContainsKey($Name)) {
        return [pscustomobject]@{ Image=(Assert-VersionedImage $Name ([string]$ImageOverrides[$Name])); Source='Override'; Revision=$null }
    }
    if ($App) {
        $revisionName = $App.properties.latestRevisionName
        if (-not $revisionName -or $App.properties.latestReadyRevisionName -ne $revisionName) {
            throw "$Name tiene una revision pendiente o fallida. Espera a que termine el CD o resuelve esa revision antes de desplegar todo."
        }
        $revision = Invoke-AzureJson @('containerapp','revision','show','--resource-group',$resourceGroup,
            '--name',$Name,'--revision',$revisionName)
        $containers = @($revision.properties.template.containers | Where-Object name -eq $Name)
        if ($containers.Count -ne 1) { throw "No se pudo identificar la imagen desplegada de $Name." }
        return [pscustomobject]@{ Image=(Assert-VersionedImage $Name $containers[0].image); Source='Azure'; Revision=$revisionName }
    }
    if ($Parameters.containerImage -and $Parameters.containerImage.value) {
        return [pscustomobject]@{ Image=(Assert-VersionedImage $Name $Parameters.containerImage.value); Source='Template'; Revision=$null }
    }
    throw "$Name no existe en Azure. Indica su imagen inicial en -ImageOverrides o en el parametro containerImage; no hay version por defecto."
}
function Assert-UnchangedImage($Plan) {
    if ($Plan.ImageSelection.Source -ne 'Azure') { return }
    $current = Invoke-AzureJson @('containerapp','show','--resource-group',$resourceGroup,'--name',$Plan.Name)
    if ($current.properties.latestRevisionName -ne $Plan.ImageSelection.Revision -or
        $current.properties.latestReadyRevisionName -ne $Plan.ImageSelection.Revision) {
        throw "La revision de $($Plan.Name) cambio durante la validacion. No se sobrescribio su nueva version: espera al CD y vuelve a ejecutar Deploy-All."
    }
}
function Read-PrivateJson([string]$Url) {
    if ($Url -notmatch '^https://[a-z0-9.-]+\.azurecontainerapps\.io/[a-zA-Z0-9/_.-]+$') {
        throw 'URL de comprobacion inesperada.'
    }
    $text = Invoke-AzureText @('containerapp','exec','--resource-group',$resourceGroup,
        '--name','config-server','--command',('wget -q -T 15 -O- --header=Accept:application/json ' + $Url))
    $clean = [regex]::Replace($text, '\x1B\][^\x07]*(?:\x07|\x1B\\)', '')
    $clean = [regex]::Replace($clean, '\x1B\[[0-?]*[ -/]*[@-~]', '')
    $first = $clean.IndexOf('{'); $last = $clean.LastIndexOf('}')
    if ($first -lt 0 -or $last -lt $first) { throw 'La comprobacion no devolvio JSON.' }
    return ($clean.Substring($first,$last-$first+1) | ConvertFrom-Json)
}
function Get-DatabaseCheck($Plan) {
    $oldPassword = $env:ORDERMANAGEMENT_CHECK_DB_PASSWORD
    try {
        $env:ORDERMANAGEMENT_CHECK_DB_PASSWORD = $Plan.SecretMap['db-password']
        $ErrorActionPreference = 'Continue'
        $PSNativeCommandUseErrorActionPreference = $false
        $javaArguments = @('-cp',$PostgresDriver,(Join-Path $PSScriptRoot 'CheckDatabasePermissions.java'),
            $Plan.Env[($Plan.Db[0] + '_DB_URL')].value,$Plan.Db[2])
        $lines = @(& java @javaArguments 2>&1)
        $code = $LASTEXITCODE
        if ($code -ne 0) { throw "No se pudo conectar a $($Plan.Db[1]) como $($Plan.Db[2]). Revisa credenciales, CONNECT y acceso desde tu PC." }
        return ((($lines | ForEach-Object { $_.ToString() }) -join "`n") | ConvertFrom-Json)
    } finally { $env:ORDERMANAGEMENT_CHECK_DB_PASSWORD = $oldPassword }
}
function Ensure-AppStarted([string]$Name) {
    $app = Invoke-AzureJson @('containerapp','show','--resource-group',$resourceGroup,'--name',$Name)
    if ($app.properties.runningStatus -in @('Stopped','Stopping')) {
        Write-Host "Iniciando $Name..."
        Invoke-AzureText @('rest','--method','POST','--url',
            ("https://management.azure.com/subscriptions/$subscriptionId/resourceGroups/$resourceGroup/providers/Microsoft.App/containerApps/$Name/start?api-version=$apiVersion")) | Out-Null
    }
    $revisions = @(Invoke-AzureJson @('containerapp','revision','list','--resource-group',$resourceGroup,'--name',$Name))
    if (@($revisions | Where-Object { $_.properties.active }).Count -eq 0) {
        $revision = $app.properties.latestRevisionName
        if (-not $revision) { throw "No hay revision que activar en $Name." }
        Invoke-AzureText @('containerapp','revision','activate','--resource-group',$resourceGroup,
            '--name',$Name,'--revision',$revision) | Out-Null
    }
}
function Wait-Service($Plan) {
    $lastReason = 'Todavia no hay respuesta.'
    for ($attempt=1; $attempt -le $VerificationAttempts; $attempt++) {
        Write-Host ("Comprobando {0} ({1}/{2})..." -f $Plan.Name,$attempt,$VerificationAttempts)
        try {
            $health = Read-PrivateJson ($Plan.Url + '/actuator/health')
            if ($health.status -ne 'UP') { throw "Estado general: $($health.status)" }
            if ($Plan.Db -and $health.components.db.status -ne 'UP') { throw 'PostgreSQL no informa UP.' }
            if ($Plan.SecretMap.ContainsKey('redis-url') -and $health.components.redis.status -ne 'UP') { throw 'Redis no informa UP.' }
            if ($Plan.Name -like 'msvc-*') {
                $registry = Read-PrivateJson ($script:plans['eureka-server'].Url + '/eureka/apps')
                $app = @($registry.applications.application | Where-Object { $_.name -eq $Plan.Name.ToUpperInvariant() })
                $instances = @($app | ForEach-Object { $_.instance })
                if (@($instances | Where-Object { $_.status -eq 'UP' -and
                        $_.hostName -eq $Plan.HostName -and $_.securePort.'@enabled' -eq 'true' -and
                        $_.securePort.'$' -eq 443 }).Count -eq 0) { throw 'No se confirma el registro UP en Eureka con HTTPS/443.' }
            }
            if ($Plan.Name -eq 'msvc-oauth') {
                $metadata = Read-PrivateJson ($Plan.Url + '/.well-known/openid-configuration')
                if ($metadata.issuer -ne $Plan.Url -or $metadata.jwks_uri -ne ($Plan.Url + '/oauth2/jwks')) {
                    throw 'Los metadatos OAuth no anuncian las URLs HTTPS esperadas.'
                }
            }
            return [pscustomobject]@{ Service=$Plan.Name; Health='UP'; PostgreSQL=$(if ($Plan.Db) {'UP'} else {'-'});
                Redis=$(if ($Plan.SecretMap.ContainsKey('redis-url')) {'UP'} else {'-'});
                Eureka=$(if ($Plan.Name -like 'msvc-*') {'UP'} else {'-'}); Url=$Plan.Url }
        } catch { $lastReason = Protect-Text $_.Exception.Message }
        if ($attempt -lt $VerificationAttempts) { Start-Sleep -Seconds $VerificationIntervalSeconds }
    }
    throw "No se confirmo $($Plan.Name): $lastReason. Los recursos ya desplegados se conservan. Revisa sus logs y vuelve a ejecutar el script."
}

try {
    if ($ValidateOnly -and $StartOnly) { throw 'Usa ValidateOnly o StartOnly, no ambos.' }
    if ($StartOnly -and $ImageOverrides.Count -gt 0) { throw 'StartOnly no cambia imagenes; no uses ImageOverrides en ese modo.' }
    foreach ($key in $ImageOverrides.Keys) {
        if ($key -notin $order) { throw "Servicio desconocido en ImageOverrides: $key" }
    }
    Get-Command az -ErrorAction Stop | Out-Null
    Get-Command java -ErrorAction Stop | Out-Null
    if (-not $PostgresDriver) {
        $driverRoot = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.m2/repository/org/postgresql/postgresql'
        $driver = Get-ChildItem -LiteralPath $driverRoot -Filter 'postgresql-*.jar' -Recurse -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -notmatch '-(sources|javadoc)\.jar$' -and $_.Directory.Name -match '^\d+\.\d+\.\d+$' } |
            Sort-Object { [version]$_.Directory.Name } -Descending | Select-Object -First 1
        if (-not $driver) { throw 'Falta el driver PostgreSQL en Maven local. Ejecuta mvnw.cmd dependency:go-offline en msvc-products o indica -PostgresDriver ruta.jar.' }
        $PostgresDriver = $driver.FullName
    }
    $PostgresDriver = (Resolve-Path -LiteralPath $PostgresDriver).Path
    $account = Invoke-AzureJson @('account','show')
    if ($account.id -ne $subscriptionId -or $account.state -ne 'Enabled') { throw 'La suscripcion esperada no esta activa.' }
    $environment = Invoke-AzureJson @('containerapp','env','show','--resource-group',$resourceGroup,'--name',$environmentName)
    if ($environment.properties.provisioningState -ne 'Succeeded') { throw 'El entorno compartido no esta listo.' }
    $domain = $environment.properties.defaultDomain
    if ($domain -notmatch '^[a-z0-9-]+\.canadacentral\.azurecontainerapps\.io$') { throw 'Dominio o region inesperados del entorno.' }
    $environmentId = "/subscriptions/$subscriptionId/resourceGroups/$resourceGroup/providers/Microsoft.App/managedEnvironments/$environmentName"
    $existing = @(Invoke-AzureJson @('containerapp','list','--resource-group',$resourceGroup))
    $imageIssues = @()
    foreach ($name in $order) {
        $parameterFile = Join-Path $PSScriptRoot "params.$name.json"
        $document = Get-Content -LiteralPath $parameterFile -Raw -Encoding UTF8 | ConvertFrom-Json
        $p = $document.parameters
        if ($p.name.value -ne $name -or $p.subscriptionId.value -ne $subscriptionId -or
            $p.environmentId.value -ine $environmentId -or $p.location.value -ne 'canadacentral') { throw "Destino inesperado en params.$name.json." }
        if (@($p.containers.value).Count -ne 1 -or $p.ingress.value.targetPort -ne $ports[[array]::IndexOf($order,$name)]) { throw "Contenedor o puerto inesperado: $name." }
        $public = $name -in @('msvc-oauth','msvc-gateway')
        if ([bool]$p.ingress.value.external -ne $public) { throw "Ingreso publico/interno inesperado: $name." }
        $container = $p.containers.value[0]
        $imageSelection = $null
        if (-not $StartOnly) {
            try {
                $app = @($existing | Where-Object name -eq $name)
                if ($app.Count -gt 1) { throw "Aplicacion duplicada en Azure: $name" }
                $imageSelection = Select-ServiceImage $name ($app | Select-Object -First 1) $p
                $p | Add-Member -NotePropertyName containerImage -NotePropertyValue ([pscustomobject]@{value=$imageSelection.Image}) -Force
                Write-Host ("Imagen de {0} ({1}): {2}" -f $name,$imageSelection.Source,$imageSelection.Image)
            } catch { $imageIssues += $_.Exception.Message }
        }
        $secretMap = @{}; $secretsFile = $null
        if ($name -like 'msvc-*' -or (Test-Path -LiteralPath (Join-Path $PSScriptRoot "secrets.$name.local.json"))) {
            $secretsFile = Join-Path $PSScriptRoot "secrets.$name.local.json"
            $secrets = @((Get-Content -LiteralPath $secretsFile -Raw -Encoding UTF8 | ConvertFrom-Json).parameters.secrets.value.arrayValue)
            foreach ($secret in $secrets) {
                if ([string]::IsNullOrWhiteSpace($secret.value) -or $secret.value -match '^<.*>$|PEGA_AQUI|AQUI_TU_') { throw "Completa $($secret.name) en secrets.$name.local.json." }
                if ($secretMap.ContainsKey($secret.name)) { throw "Secreto duplicado en $name." }
                $secretMap[$secret.name] = [string]$secret.value; $script:redactions += [string]$secret.value
            }
        }
        $envMap = @{}
        foreach ($entry in $container.env) {
            if ($envMap.ContainsKey($entry.name)) { throw "Variable duplicada en $name." }
            $envMap[$entry.name] = $entry
            if ($entry.secretRef -and -not $secretMap.ContainsKey($entry.secretRef)) { throw "Falta $($entry.secretRef) en $name." }
        }
        if ($secretMap.ContainsKey('redis-url')) {
            $uri = [uri]$secretMap['redis-url']
            if ($uri.Scheme -ne 'rediss' -or $uri.Host -ne 'redis-order-management.canadacentral.redis.azure.net' -or
                $uri.Port -ne 10000 -or $uri.AbsolutePath -ne '/0' -or $uri.UserInfo -notmatch '^default:(.+)$') { throw "URL Redis inesperada en $name." }
            $script:redactions += [uri]::UnescapeDataString($Matches[1])
        }
        $hostName = if ($public) { "$name.$domain" } else { "$name.internal.$domain" }
        $url = 'https://' + $hostName
        Set-EnvironmentValue $container 'SERVER_FORWARD_HEADERS_STRATEGY' 'framework'
        Set-EnvironmentValue $container 'SPRING_DOCKER_COMPOSE_ENABLED' 'false'
        if ($name -ne 'config-server') { Set-EnvironmentValue $container 'CONFIG_SERVER_URL' "https://config-server.internal.$domain" }
        if ($name -like 'msvc-*') {
            foreach ($item in @(@('EUREKA_URL',"https://eureka-server.internal.$domain/eureka/"),
                @('EUREKA_HOSTNAME',$hostName),@('EUREKA_PORT','443'),@('EUREKA_NON_SECURE_PORT_ENABLED','false'),
                @('EUREKA_SECURE_PORT','443'),@('EUREKA_SECURE_PORT_ENABLED','true'),@('EUREKA_HOME_PAGE_URL',($url + '/')),
                @('EUREKA_STATUS_PAGE_URL',($url + '/actuator/info')),@('EUREKA_HEALTH_CHECK_URL',($url + '/actuator/health')))) {
                Set-EnvironmentValue $container $item[0] $item[1]
            }
        }
        $oauthUrl = "https://msvc-oauth.$domain"
        $redirect = "https://msvc-gateway.$domain/login/oauth2/code/client-gateway-app"
        $overrides = @{}
        if ($name -eq 'msvc-oauth') {
            $overrides['spring.security.oauth2.authorizationserver.issuer'] = $oauthUrl
            $overrides['client.redirect-uri'] = $redirect
        }
        if ($name -eq 'msvc-gateway') {
            $overrides['spring.security.oauth2.resourceserver.jwt.issuer-uri'] = $oauthUrl
            $overrides['spring.security.oauth2.client.provider.spring.issuer-uri'] = $oauthUrl
            $overrides['spring.security.oauth2.client.registration.client-gateway-app.redirect-uri'] = $redirect
        }
        if ($overrides.Count -gt 0) {
            if ($envMap.ContainsKey('SPRING_APPLICATION_JSON')) { throw "Revisa el SPRING_APPLICATION_JSON existente de $name antes de combinar URLs OAuth." }
            Set-EnvironmentValue $container 'SPRING_APPLICATION_JSON' ($overrides | ConvertTo-Json -Compress)
        }
        $db = $databases[$name]
        if ($db) {
            $expectedUrl = "jdbc:postgresql://$postgresServer.postgres.database.azure.com:5432/$($db[1])?sslmode=require"
            if ($envMap[($db[0] + '_DB_URL')].value -ne $expectedUrl -or $envMap[($db[0] + '_DB_USERNAME')].value -ne $db[2]) { throw "Base o usuario inesperados en $name." }
        }
        $runtimeFile = Join-Path ([IO.Path]::GetTempPath()) "ordermanagement-all-$runId-$name.json"
        [IO.File]::WriteAllText($runtimeFile, ($document | ConvertTo-Json -Depth 40), [Text.UTF8Encoding]::new($false))
        $runtimeFiles += $runtimeFile
        $script:plans[$name] = [pscustomobject]@{ Name=$name; Url=$url; HostName=$hostName; Db=$db;
            Env=$envMap; SecretMap=$secretMap; RuntimeFile=$runtimeFile; SecretsFile=$secretsFile; ImageSelection=$imageSelection }
    }
    if ($imageIssues.Count -gt 0) { throw ($imageIssues -join "`n") }
    if ($script:plans['msvc-oauth'].SecretMap['oauth-client-secret'] -cne $script:plans['msvc-gateway'].SecretMap['oauth-client-secret']) { throw 'OAuth y Gateway tienen distintos oauth-client-secret.' }
    foreach ($name in @('msvc-customer','msvc-orders')) {
        if ($script:plans[$name].SecretMap['oauth-public-key'].Trim() -cne $script:plans['msvc-oauth'].SecretMap['oauth-public-key'].Trim()) { throw "La clave publica OAuth no coincide en $name." }
    }
    $redisReference = $script:plans['msvc-products'].SecretMap['redis-url']
    foreach ($plan in $script:plans.Values) {
        if ($plan.SecretMap.ContainsKey('redis-url') -and $plan.SecretMap['redis-url'] -cne $redisReference) { throw "La URL/clave Redis no coincide en $($plan.Name)." }
    }
    if ($StartOnly) {
        $absent = @($order | Where-Object { $_ -notin @($existing.name) })
        if ($absent.Count -gt 0) { throw ('StartOnly no crea servicios. Faltan: ' + ($absent -join ', ') + '. Ejecuta primero sin StartOnly.') }
    }
    $deployments = @(Invoke-AzureJson @('deployment','group','list','--resource-group',$resourceGroup))
    if (@($deployments | Where-Object { $_.properties.provisioningState -in @('Running','Accepted','Creating') }).Count -gt 0) { throw 'Hay otro despliegue en curso en el grupo. Espera a que termine antes de ejecutar este script.' }
    $postgres = Invoke-AzureJson @('postgres','flexible-server','show','--resource-group',$resourceGroup,'--name',$postgresServer)
    if ($postgres.state -eq 'Stopped' -and -not $ValidateOnly) {
        Write-Host 'Iniciando PostgreSQL...'
        Invoke-AzureText @('postgres','flexible-server','start','--resource-group',$resourceGroup,'--name',$postgresServer) | Out-Null
        $postgres = Invoke-AzureJson @('postgres','flexible-server','show','--resource-group',$resourceGroup,'--name',$postgresServer)
    }
    if ($postgres.state -ne 'Ready') { throw 'PostgreSQL debe estar Ready. ValidateOnly no inicia un servidor detenido.' }
    Invoke-AzureJson @('resource','show','--ids',("/subscriptions/$subscriptionId/resourceGroups/$resourceGroup/providers/Microsoft.Cache/redisEnterprise/redis-order-management")) | Out-Null
    $rules = @(Invoke-AzureJson @('postgres','flexible-server','firewall-rule','list','--resource-group',$resourceGroup,'--server-name',$postgresServer))
    if (@($rules | Where-Object { $_.startIpAddress -eq '0.0.0.0' -and $_.endIpAddress -eq '0.0.0.0' }).Count -eq 0) {
        throw 'Falta la regla de acceso desde Azure ya elegida para el laboratorio. Este script no modifica ni amplia el firewall.'
    }
    $databaseIssues = @()
    foreach ($name in $order) {
        $plan = $script:plans[$name]
        if (-not $plan.Db) { continue }
        try {
            $check = Get-DatabaseCheck $plan
            Write-Host ("{0}: CONNECT={1}, USAGE={2}, CREATE={3}, TLS={4}" -f $check.database,$check.connect,$check.usage,$check.create,$check.tls)
            if ($check.database -ne $plan.Db[1] -or $check.user -ne $plan.Db[2] -or
                -not $check.connect -or -not $check.usage -or -not $check.create -or -not $check.tls) {
                $databaseIssues += "$name : ejecuta grant-$name-schema.sql como administrador en $($plan.Db[1]) y confirma la transaccion."
            }
        } catch { $databaseIssues += (Protect-Text $_.Exception.Message) }
    }
    if ($databaseIssues.Count -gt 0 -and -not $ValidateOnly) { throw ($databaseIssues -join "`n") }
    if (-not $StartOnly) {
        foreach ($name in $order) {
            $plan = $script:plans[$name]
            $arguments = @('--resource-group',$resourceGroup,'--name',("all-$name"),
                '--mode','Incremental','--template-file',(Join-Path $PSScriptRoot 'template.json'),
                '--parameters',('@' + $plan.RuntimeFile))
            if ($plan.SecretsFile) { $arguments += ('@' + $plan.SecretsFile) }
            $arguments += @('createEnvironment=false','minReplicas=1','maxReplicas=1')
            $plan | Add-Member -NotePropertyName DeployArguments -NotePropertyValue $arguments
            Write-Host "Validando plantilla de $name..."
            Invoke-AzureJson (@('deployment','group','validate') + $arguments) | Out-Null
        }
    }
    if ($ValidateOnly) {
        if ($databaseIssues.Count -gt 0) { throw ("Plantillas validadas, pero faltan permisos/conexiones SQL:`n" + ($databaseIssues -join "`n")) }
        Write-Host 'VALIDACION OK: ocho plantillas y cuatro conexiones SQL. No se desplegaron ni iniciaron recursos.'
        return
    }
    foreach ($name in $order) {
        $plan = $script:plans[$name]
        if (-not $StartOnly) {
            Assert-UnchangedImage $plan
            Write-Host "Desplegando $name (1 replica)..."
            Invoke-AzureJson (@('deployment','group','create') + $plan.DeployArguments) | Out-Null
        }
        Ensure-AppStarted $name
        $result = Wait-Service $plan
        $results += $result
        Write-Host "OK: $name"
    }
    $results | Format-Table Service,Health,PostgreSQL,Redis,Eureka -AutoSize | Out-Host
    Write-Host ('Gateway: ' + $script:plans['msvc-gateway'].Url)
    Write-Host ('OAuth: ' + $script:plans['msvc-oauth'].Url)
    Write-Host 'OK: los ocho servicios estan UP. Cada aplicacion queda con una replica activa.'
} catch {
    throw (Protect-Text $_.Exception.Message)
} finally {
    foreach ($path in $runtimeFiles) {
        if ([IO.Path]::GetDirectoryName($path) -eq [IO.Path]::GetTempPath().TrimEnd('\','/') -and
            [IO.Path]::GetFileName($path).StartsWith('ordermanagement-all-' + $runId + '-')) {
            Remove-Item -LiteralPath $path -Force -ErrorAction SilentlyContinue
        }
    }
}
