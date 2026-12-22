# Read-only validation. It does not create stacks, change sets, policies or application resources.
param([switch]$IncludeAwsChecks)
. "$PSScriptRoot/Common.ps1"
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$python = Join-Path $root 'runtime/aws/.tools/Scripts/python.exe'
$lint = Join-Path $root 'runtime/aws/.tools/Scripts/cfn-lint.exe'
$guard = Join-Path $root 'runtime/aws/.bin/cfn-guard-v3-x86_64-windows-latest/cfn-guard.exe'
$templates = @((Join-Path $PSScriptRoot 'foundation.yaml'), (Join-Path $PSScriptRoot 'edge.yaml'))
if (-not (Test-Path -LiteralPath $lint) -or -not (Test-Path -LiteralPath $guard)) {
    throw 'Validators are missing. Follow docs/AWS-STEP-3.md to install the pinned tools.'
}
& $lint -r $LabRegion -t @templates --format json
if ($LASTEXITCODE -ne 0) { throw 'cfn-lint found issues.' }
& $guard validate --rules (Join-Path $PSScriptRoot 'lab.guard') --data @templates --output-format json
if ($LASTEXITCODE -ne 0) { throw 'cfn-guard found issues.' }
if ($IncludeAwsChecks) {
    Assert-LabAccount
    foreach ($template in $templates) {
        $null = Invoke-LabAws -Arguments @('cloudformation', 'validate-template', '--template-body', "file://$template")
        Write-Host "AWS validate-template OK: $([IO.Path]::GetFileName($template))"
    }
    & $python (Join-Path $PSScriptRoot 'validate-iam.py')
    if ($LASTEXITCODE -ne 0) { throw 'Review the IAM validation findings.' }
}
Write-Host 'Validation completed. Runtime provisioning and change-set pre-deployment checks are separate.'
