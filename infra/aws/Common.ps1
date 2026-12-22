# Shared read helpers. Dot-source this file; importing it does not create resources.
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$LabRegion = 'us-east-2'

function Invoke-LabAws {
    param([Parameter(Mandatory)][string[]]$Arguments)
    $result = & aws @Arguments --region $LabRegion --no-cli-pager --output json
    if ($LASTEXITCODE -ne 0) { throw "AWS CLI failed: $($Arguments[0]) $($Arguments[1])" }
    if ($result) { return ($result -join "`n" | ConvertFrom-Json) }
}

function Assert-LabAccount {
    $identity = Invoke-LabAws -Arguments @('sts', 'get-caller-identity')
    if (-not $identity.Account.EndsWith('4466')) {
        throw 'The active account is not the selected lab account ending in 4466.'
    }
}

function Get-LabOutputs {
    param([Parameter(Mandatory)][string]$StackName)
    $response = Invoke-LabAws -Arguments @('cloudformation', 'describe-stacks', '--stack-name', $StackName)
    $values = @{}
    foreach ($item in $response.Stacks[0].Outputs) { $values[$item.OutputKey] = $item.OutputValue }
    return $values
}

function Write-LabJson {
    param([Parameter(Mandatory)]$Value, [Parameter(Mandatory)][string]$Path)
    [IO.File]::WriteAllText($Path, ($Value | ConvertTo-Json -Depth 30), [Text.UTF8Encoding]::new($false))
}
