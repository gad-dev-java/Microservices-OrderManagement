param([string]$FoundationStack = 'om-lab-foundation')
. "$PSScriptRoot/Common.ps1"
Assert-LabAccount
$outputs = Get-LabOutputs -StackName $FoundationStack
$info = Invoke-LabAws -Arguments @('ssm', 'describe-instance-information', '--filters',
    "Key=InstanceIds,Values=$($outputs.MongoInstanceId)")
if (-not $info.InstanceInformationList -or $info.InstanceInformationList[0].PingStatus -ne 'Online') {
    throw 'The MongoDB EC2 instance is not Online in SSM yet. Wait and retry; do not open SSH.'
}
$config = @{}
foreach ($name in @('PostgresHost', 'MongoHost', 'RdsAdminSecretArn', 'CustomerDbSecretArn',
                    'ProductsDbSecretArn', 'MongoAdminSecretArn', 'OrdersMongoSecretArn', 'DetailsMongoSecretArn',
                    'RedisHost', 'RedisSecretArn')) {
    $config[$name] = $outputs[$name]
}
$configBase64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes(($config | ConvertTo-Json -Compress)))
$scriptBase64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $PSScriptRoot 'bootstrap-data.py')))
$shell = @"
set -eu
cloud-init status --wait || test -f /opt/ordermanagement/host-ready
test -f /opt/ordermanagement/host-ready
echo '$scriptBase64' | base64 --decode > /opt/ordermanagement/bootstrap-data.py
chmod 700 /opt/ordermanagement/bootstrap-data.py
python3 /opt/ordermanagement/bootstrap-data.py '$configBase64'
"@
$request = @{
    DocumentName = 'AWS-RunShellScript'
    InstanceIds = @($outputs.MongoInstanceId)
    Comment = 'Initialize disposable lab databases; credentials fetched privately with the instance role'
    TimeoutSeconds = 600
    Parameters = @{ commands = @($shell); executionTimeout = @('1200') }
}
$requestPath = Join-Path ([IO.Path]::GetTempPath()) ('om-lab-ssm-' + [guid]::NewGuid() + '.json')
try {
    # Contains code, endpoints and ARNs only. No secret values are embedded in this SSM request.
    Write-LabJson -Value $request -Path $requestPath
    $response = Invoke-LabAws -Arguments @('ssm', 'send-command', '--cli-input-json', "file://$requestPath")
    $commandId = $response.Command.CommandId
    Write-Host "SSM command: $commandId. Waiting for initialization..."
    $deadline = [DateTime]::UtcNow.AddMinutes(25)
    do {
        Start-Sleep -Seconds 10
        $invocations = Invoke-LabAws -Arguments @('ssm', 'list-command-invocations', '--command-id', $commandId, '--details')
        if ($invocations.CommandInvocations.Count -eq 0) { continue }
        $item = $invocations.CommandInvocations[0]
        if ($item.Status -eq 'Success') {
            foreach ($plugin in $item.CommandPlugins) { Write-Host $plugin.Output }
            Write-Host 'Data initialization completed.'
            return
        }
        if ($item.Status -in @('Failed', 'Cancelled', 'TimedOut', 'Cancelling')) {
            foreach ($plugin in $item.CommandPlugins) { Write-Host $plugin.Output }
            throw 'SSM initialization failed; fix the host/configuration before step 4.'
        }
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Timed out waiting. Check command $commandId in Systems Manager before retrying."
} finally {
    if (Test-Path -LiteralPath $requestPath) { Remove-Item -LiteralPath $requestPath -Force }
}
