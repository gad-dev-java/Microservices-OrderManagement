#requires -Version 7.0
[CmdletBinding()]
param(
    [switch]$Stop,
    [ValidateRange(30, 1800)]
    [int]$StartupTimeoutSeconds = 300
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$script:RepoRoot = Split-Path -Parent $PSScriptRoot
$script:RunRoot = Join-Path $script:RepoRoot 'runtime/local-services'
$script:StateFile = Join-Path $script:RunRoot 'processes.json'
$script:Launcher = Join-Path $PSScriptRoot 'Start-Service.ps1'
$script:Tracked = @{}
$script:ExternalServices = @{}
$script:StartedThisRun = 0
$script:Services = @(
    [pscustomobject]@{ Name = 'config-server'; Port = 8888 },
    [pscustomobject]@{ Name = 'eureka-server'; Port = 8761 },
    [pscustomobject]@{ Name = 'msvc-customer'; Port = 18032 },
    [pscustomobject]@{ Name = 'msvc-products'; Port = 18031 },
    [pscustomobject]@{ Name = 'msvc-orders'; Port = 18033 },
    [pscustomobject]@{ Name = 'msvc-details-order'; Port = 18034 },
    [pscustomobject]@{ Name = 'msvc-oauth'; Port = 9100 },
    [pscustomobject]@{ Name = 'msvc-gateway'; Port = 8080 }
)

function Get-LauncherCommand([string]$Service) {
    $quotedPath = $script:Launcher.Replace("'", "''")
    $command = "& '$quotedPath' -Service '$Service'"
    [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($command))
}

function Read-LocalSettings([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { throw "Falta $Path." }
    $settings = @{}
    $lineNumber = 0
    foreach ($line in Get-Content -LiteralPath $Path -Encoding UTF8) {
        $lineNumber++
        if ($line -match '^\s*(#|$)') { continue }
        if ($line -notmatch '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
            throw "Formato no valido en $Path, linea $lineNumber."
        }
        $name = $Matches[1]
        $value = $Matches[2].Trim()
        if ($value.Length -ge 2 -and (
                ($value.StartsWith('"') -and $value.EndsWith('"')) -or
                ($value.StartsWith("'") -and $value.EndsWith("'")))) {
            $value = $value.Substring(1, $value.Length - 2)
        }
        if (-not $value -or $value -like 'REPLACE_*' -or $settings.ContainsKey($name)) {
            throw "Completa o corrige la variable $name en $Path."
        }
        $settings[$name] = $value
    }
    return $settings
}

function Read-LocalState {
    $script:Tracked = @{}
    if (-not (Test-Path -LiteralPath $script:StateFile)) { return }
    $records = @(Get-Content -LiteralPath $script:StateFile -Raw | ConvertFrom-Json)
    foreach ($record in $records) {
        if ($record.Service -notin $script:Services.Name) { throw 'Estado local con un servicio desconocido.' }
        $script:Tracked[$record.Service] = $record
    }
}

function Save-LocalState {
    $json = ConvertTo-Json -InputObject @($script:Tracked.Values) -Depth 4
    $temporaryFile = "$script:StateFile.tmp"
    [IO.File]::WriteAllText($temporaryFile, $json, [Text.UTF8Encoding]::new($false))
    Move-Item -LiteralPath $temporaryFile -Destination $script:StateFile -Force
}

function Get-OwnedProcess($Record) {
    $process = Get-Process -Id $Record.ProcessId -ErrorAction SilentlyContinue
    if (-not $process) { return $null }
    $expectedStart = ([datetime]$Record.StartedUtc).ToUniversalTime()
    $sameStart = [Math]::Abs(($process.StartTime.ToUniversalTime() - $expectedStart).TotalSeconds) -lt 1
    $commandLine = (Get-CimInstance Win32_Process -Filter "ProcessId = $($Record.ProcessId)").CommandLine
    $expectedCommand = Get-LauncherCommand $Record.Service
    if (-not $sameStart -or -not $commandLine -or -not $commandLine.Contains($expectedCommand)) {
        throw "El PID guardado para $($Record.Service) pertenece a otro proceso. No se modificara. Revisa $script:StateFile."
    }
    return $process
}

function Test-LocalPort([int]$Port) {
    $client = [Net.Sockets.TcpClient]::new()
    try { return $client.ConnectAsync('127.0.0.1', $Port).Wait(500) -and $client.Connected }
    catch { return $false }
    finally { $client.Dispose() }
}

function Get-LocalResponse([string]$Uri, [string]$Accept = 'application/json') {
    $handler = [Net.Http.HttpClientHandler]::new()
    $handler.UseProxy = $false
    $handler.AllowAutoRedirect = $false
    $client = [Net.Http.HttpClient]::new($handler)
    $client.Timeout = [TimeSpan]::FromSeconds(3)
    $client.DefaultRequestHeaders.Accept.ParseAdd($Accept)
    $response = $null
    try {
        $response = $client.GetAsync($Uri).GetAwaiter().GetResult()
        return [pscustomobject]@{
            Code = [int]$response.StatusCode
            Body = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        }
    }
    catch { return $null }
    finally {
        if ($response) { $response.Dispose() }
        $client.Dispose()
    }
}

function Test-ServiceHealth([int]$Port) {
    $response = Get-LocalResponse "http://127.0.0.1:$Port/actuator/health"
    if (-not $response -or $response.Code -ne 200) { return $false }
    try { return ($response.Body | ConvertFrom-Json).status -eq 'UP' }
    catch { return $false }
}

function Test-ServiceIdentity($Service) {
    $response = Get-LocalResponse "http://127.0.0.1:$($Service.Port)/actuator/prometheus" 'text/plain'
    if (-not $response -or $response.Code -ne 200) { return $false }
    $name = [regex]::Escape($Service.Name)
    return $response.Body -match ('(?m)^[A-Za-z_:][A-Za-z0-9_:]*\{[^\r\n}]*\bapplication="' + $name + '"[,}]')
}

function Test-StartedService($Service) {
    if (-not (Test-ServiceHealth $Service.Port)) { return $false }
    if ($script:ExternalServices.ContainsKey($Service.Name)) { return Test-ServiceIdentity $Service }
    return $true
}

function Test-EurekaRegistration($Service) {
    $response = Get-LocalResponse "http://127.0.0.1:8761/eureka/apps/$($Service.Name.ToUpperInvariant())"
    if (-not $response -or $response.Code -ne 200) { return $false }
    try {
        $instances = @(($response.Body | ConvertFrom-Json).application.instance)
        return @($instances | Where-Object {
            $_.status -eq 'UP' -and [int]$_.port.'$' -eq $Service.Port
        }).Count -gt 0
    }
    catch { return $false }
}

function Wait-LocalReady([string]$Name, [scriptblock]$Probe, [int]$Timeout, $Record = $null) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    do {
        if ($Record -and -not (Get-OwnedProcess $Record)) {
            throw "$Name termino antes de estar listo. Revisa $($Record.LogDirectory)."
        }
        if (& $Probe) { return }
        if ($timer.Elapsed.TotalSeconds -ge $Timeout) { break }
        Start-Sleep -Seconds 2
    } while ($true)
    throw "Timeout esperando $Name ($Timeout segundos). Revisa los logs en $script:RunRoot."
}

function Invoke-ObservabilityCompose([string]$Action, [string]$LogFile) {
    $envFile = Join-Path $script:RepoRoot 'infra/observability/.env'
    $composeFile = Join-Path $script:RepoRoot 'infra/observability/compose.yaml'
    $arguments = @('compose', '--env-file', $envFile, '-f', $composeFile, $Action)
    if ($Action -eq 'up') { $arguments += '-d' }
    & docker @arguments *> $LogFile
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose fallo. Revisa $LogFile." }
}

function Assert-LocalPrerequisites {
    if (-not $IsWindows) { throw 'Este lanzador requiere Windows y PowerShell 7.' }
    $null = Get-Command docker -ErrorAction Stop
    $java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { (Get-Command java).Source }
    $version = (& $java -version 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0 -or $version -notmatch 'version\s+"21(?:\.|"|-)') { throw 'Configura JDK 21 en JAVA_HOME/PATH.' }
    & docker info --format '{{.ServerVersion}}' *> $null
    if ($LASTEXITCODE -ne 0) { throw 'Inicia Docker Desktop antes de continuar.' }
    $null = Read-LocalSettings (Join-Path $script:RepoRoot 'infra/observability/.env')
    foreach ($service in $script:Services) {
        $name = $service.Name -replace '^msvc-', ''
        $path = Join-Path $script:RepoRoot "runtime/$name.env"
        $settings = Read-LocalSettings $path
        $profiles = @($settings['SPRING_PROFILES_ACTIVE'] -split ',' | ForEach-Object { $_.Trim() })
        if ('observability-local' -notin $profiles -or 'observability-cloud' -in $profiles) {
            throw "Activa observability-local y desactiva observability-cloud en $path."
        }
        if ($service.Name -eq 'config-server' -and 'git' -notin $profiles -and 'native' -notin $profiles) {
            throw "Conserva tambien git (o native) en los perfiles de $path."
        }
        if ($settings.ContainsKey('SERVER_PORT') -and $settings['SERVER_PORT'] -ne [string]$service.Port) {
            throw "El puerto de $($service.Name) debe ser $($service.Port) para este lanzador."
        }
        if ($settings.ContainsKey('CONFIG_SERVER_URL') -and $settings['CONFIG_SERVER_URL'].TrimEnd('/') -notin @('http://localhost:8888', 'http://127.0.0.1:8888')) {
            throw "CONFIG_SERVER_URL debe apuntar al Config Server local en $path."
        }
        if (-not (Test-Path -LiteralPath (Join-Path $script:RepoRoot "$($service.Name)/mvnw.cmd"))) {
            throw "Falta el Maven Wrapper de $($service.Name)."
        }
        $record = $script:Tracked[$service.Name]
        $process = if ($record) { Get-OwnedProcess $record } else { $null }
        if ($record -and -not $process) { $script:Tracked.Remove($service.Name) }
        if (-not $process -and (Test-LocalPort $service.Port)) {
            if ((Test-ServiceHealth $service.Port) -and (Test-ServiceIdentity $service)) {
                $script:ExternalServices[$service.Name] = $true
            } else {
                throw "Puerto $($service.Port) ocupado; no se pudo confirmar $($service.Name) saludable con su etiqueta de aplicacion. Revisa la instancia iniciada manualmente; no se modificara."
            }
        }
    }
}

function Start-LocalService($Service, [string]$LogDirectory) {
    if ($script:ExternalServices.ContainsKey($Service.Name)) {
        Write-Host "  Reutilizando $($Service.Name) existente, iniciado fuera del lanzador."
        return $null
    }
    $record = $script:Tracked[$Service.Name]
    if ($record -and (Get-OwnedProcess $record)) { return $record }
    $shell = (Get-Process -Id $PID).Path
    $encoded = Get-LauncherCommand $Service.Name
    $process = Start-Process -FilePath $shell -ArgumentList @('-NoLogo', '-NoProfile', '-NonInteractive', '-EncodedCommand', $encoded) `
        -WorkingDirectory $script:RepoRoot -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput (Join-Path $LogDirectory "$($Service.Name).out.log") `
        -RedirectStandardError (Join-Path $LogDirectory "$($Service.Name).err.log")
    $record = [pscustomobject]@{
        Service = $Service.Name
        ProcessId = $process.Id
        StartedUtc = $process.StartTime.ToUniversalTime().ToString('o')
        LogDirectory = $LogDirectory
    }
    $script:Tracked[$Service.Name] = $record
    $script:StartedThisRun++
    Save-LocalState
    return $record
}

function Start-LocalStack([int]$Timeout) {
    Assert-LocalPrerequisites
    $logDirectory = Join-Path $script:RunRoot (Get-Date -Format 'yyyyMMdd-HHmmss-fff')
    $null = New-Item -ItemType Directory -Path $logDirectory -Force
    Write-Host 'Levantando Prometheus, Grafana y Jaeger...'
    Invoke-ObservabilityCompose 'up' (Join-Path $logDirectory 'observability-compose.log')
    foreach ($uri in @('http://127.0.0.1:9090/-/ready', 'http://127.0.0.1:3000/api/health', 'http://127.0.0.1:16686/api/services')) {
        Wait-LocalReady $uri { $response = Get-LocalResponse $uri; $response -and $response.Code -eq 200 } $Timeout
    }
    Wait-LocalReady 'receptor OTLP de Jaeger :4318' { Test-LocalPort 4318 } $Timeout
    foreach ($service in $script:Services) {
        Write-Host "Iniciando/verificando $($service.Name) :$($service.Port)..."
        $record = Start-LocalService $service $logDirectory
        Wait-LocalReady "$($service.Name) UP" { Test-StartedService $service } $Timeout $record
        if ($service.Name -like 'msvc-*') {
            Wait-LocalReady "$($service.Name) registrado en Eureka" { Test-EurekaRegistration $service } $Timeout $record
        }
        Write-Host "  $($service.Name): UP"
    }
    foreach ($service in $script:Services) {
        $external = $script:ExternalServices.ContainsKey($service.Name)
        if ((-not $external -and -not (Get-OwnedProcess $script:Tracked[$service.Name])) -or -not (Test-StartedService $service)) {
            throw "$($service.Name) dejo de estar disponible durante el arranque. Revisa sus logs."
        }
    }
    Write-Host "Los ocho servicios estan UP y los seis clientes registrados en Eureka. Logs de este arranque: $logDirectory"
    Write-Host 'Eureka: http://localhost:8761 | Gateway: http://localhost:8080 | Grafana: http://localhost:3000'
    Write-Host "Servicios gestionados: $($script:Tracked.Count). Servicios externos reutilizados: $($script:ExternalServices.Count)."
    Write-Host 'Para detener los procesos del lanzador y la observabilidad: .\scripts\Start-All.ps1 -Stop'
    if ($script:ExternalServices.Count -gt 0) {
        Write-Host 'Los servicios externos conservan su terminal/IntelliJ y no los detiene -Stop. Para gestionarlos con este script, detenlos alli y repite el arranque.'
    }
}

function Stop-LocalStack {
    $services = @($script:Services)
    [Array]::Reverse($services)
    foreach ($service in $services) {
        $record = $script:Tracked[$service.Name]
        if (-not $record) { continue }
        $process = Get-OwnedProcess $record
        if ($process) {
            Write-Host "Deteniendo $($service.Name) y sus procesos hijos..."
            & taskkill.exe /PID $process.Id /T /F *> $null
            if ($LASTEXITCODE -ne 0 -and -not $process.HasExited) { throw "No se pudo detener $($service.Name)." }
        }
        $script:Tracked.Remove($service.Name)
        Save-LocalState
    }
    Invoke-ObservabilityCompose 'stop' (Join-Path $script:RunRoot 'observability-stop.log')
    Write-Host 'Servicios del lanzador y observabilidad detenidos. Se conservan los volumenes; PostgreSQL y Redis no se detienen con este comando.'
}

function Invoke-LocalStack([switch]$StopStack, [int]$Timeout = 300) {
    if (-not $IsWindows) { throw 'Este lanzador requiere Windows y PowerShell 7.' }
    $null = New-Item -ItemType Directory -Path $script:RunRoot -Force
    $lock = $null
    $script:ExternalServices = @{}
    $script:StartedThisRun = 0
    try {
        try { $lock = [IO.File]::Open((Join-Path $script:RunRoot 'launcher.lock'), 'OpenOrCreate', 'ReadWrite', 'None') }
        catch { throw 'Ya hay otro arranque/parada local en curso. Espera a que termine.' }
        Read-LocalState
        if ($StopStack) { Stop-LocalStack } else { Start-LocalStack $Timeout }
    }
    catch {
        if ($StopStack) {
            Write-Warning "La parada no se completo. Revisa el error y el estado en $script:RunRoot."
        } elseif ($script:StartedThisRun -gt 0) {
            Write-Warning "El arranque se detuvo despues de iniciar $script:StartedThisRun servicio(s). Siguen en segundo plano; revisa $script:RunRoot. Puedes repetir el arranque o usar -Stop."
        } else {
            Write-Warning 'La validacion o el arranque se detuvo sin iniciar nuevos microservicios. Las instancias existentes no se modificaron.'
        }
        throw
    }
    finally { if ($lock) { $lock.Dispose() } }
}

# Dot-sourcing loads the functions for focused checks without launching processes.
if ($MyInvocation.InvocationName -ne '.') {
    Invoke-LocalStack -StopStack:$Stop -Timeout $StartupTimeoutSeconds
}
