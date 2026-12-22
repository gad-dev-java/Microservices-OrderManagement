param(
    [Parameter(Mandatory)][string]$ClientIpv4,
    [string]$FoundationStack = 'om-lab-foundation'
)
. "$PSScriptRoot/Common.ps1"
Assert-LabAccount
$address = $null
if (-not [Net.IPAddress]::TryParse($ClientIpv4, [ref]$address) -or
    $address.AddressFamily -ne [Net.Sockets.AddressFamily]::InterNetwork) {
    throw 'Provide your public IPv4 without /32 (for example 203.0.113.10).'
}
$outputs = Get-LabOutputs -StackName $FoundationStack
$prefixes = Invoke-LabAws -Arguments @('ec2', 'describe-managed-prefix-lists', '--filters',
    'Name=prefix-list-name,Values=com.amazonaws.global.cloudfront.origin-facing')
if ($prefixes.PrefixLists.Count -ne 1) { throw 'Could not resolve the CloudFront prefix list in Ohio.' }
$parameters = foreach ($name in @('VpcId', 'PrivateSubnetA', 'PrivateSubnetB', 'TasksSecurityGroupId', 'NatPublicIp')) {
    @{ ParameterKey = $name; ParameterValue = $outputs[$name] }
}
$parameters += @{ ParameterKey = 'ClientIpv4'; ParameterValue = $ClientIpv4 }
$parameters += @{ ParameterKey = 'CloudFrontPrefixListId'; ParameterValue = $prefixes.PrefixLists[0].PrefixListId }
$directory = Join-Path $PSScriptRoot '../../runtime/aws/validation'
New-Item -ItemType Directory -Force -Path $directory | Out-Null
$path = Join-Path $directory 'edge-parameters.json'
Write-LabJson -Path $path -Value $parameters
Write-Host 'Created runtime/aws/validation/edge-parameters.json (IDs and IPs only; no secrets).'
