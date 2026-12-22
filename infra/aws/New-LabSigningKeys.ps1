# Run manually AFTER foundation creation. Requires PowerShell 7, never Windows PowerShell 5.1.
# Creates a standard signing key pair; uploads separate private/public values, without printing them.
param([string]$FoundationStack = 'om-lab-foundation')
if ($PSVersionTable.PSVersion.Major -lt 7) { throw 'Use PowerShell 7 (pwsh).' }
. "$PSScriptRoot/Common.ps1"
Assert-LabAccount
$outputs = Get-LabOutputs -StackName $FoundationStack
foreach ($name in @('SigningPrivateSecretArn', 'SigningPublicSecretArn')) {
    $metadata = Invoke-LabAws -Arguments @('secretsmanager', 'describe-secret', '--secret-id', $outputs[$name])
    if ($metadata.PSObject.Properties.Name -contains 'VersionIdsToStages' -and
        @($metadata.VersionIdsToStages.PSObject.Properties).Count -gt 0) {
        throw 'A signing secret already has a version. Reuse the existing pair; this script does not rotate keys.'
    }
}
$rsa = [Security.Cryptography.RSA]::Create(3072)
$temporaryDirectory = Join-Path ([IO.Path]::GetTempPath()) ('om-lab-keys-' + [guid]::NewGuid())
try {
    # Set an owner-only Windows ACL before writing any key material.
    New-Item -ItemType Directory -Path $temporaryDirectory | Out-Null
    $acl = [Security.AccessControl.DirectorySecurity]::new()
    $acl.SetAccessRuleProtection($true, $false)
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $acl.SetOwner($sid)
    $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
        $sid, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow'))
    Set-Acl -LiteralPath $temporaryDirectory -AclObject $acl
    $values = @{
        SigningPrivateSecretArn = [Convert]::ToBase64String($rsa.ExportPkcs8PrivateKey())
        SigningPublicSecretArn = [Convert]::ToBase64String($rsa.ExportSubjectPublicKeyInfo())
    }
    foreach ($name in @('SigningPrivateSecretArn', 'SigningPublicSecretArn')) {
        $requestPath = Join-Path $temporaryDirectory ($name + '.json')
        Write-LabJson -Path $requestPath -Value @{
            SecretId = $outputs[$name]
            SecretString = (@{ value = $values[$name] } | ConvertTo-Json -Compress)
        }
        $null = Invoke-LabAws -Arguments @('secretsmanager', 'put-secret-value', '--cli-input-json', "file://$requestPath")
    }
    Write-Host 'Signing keys stored in separate Secrets Manager secrets. Values were not printed.'
} finally {
    $rsa.Dispose()
    $values = $null
    # Delete only the two known files, then their verified task-created directory; no recursive deletion.
    if (Test-Path -LiteralPath $temporaryDirectory) {
        foreach ($name in @('SigningPrivateSecretArn.json', 'SigningPublicSecretArn.json')) {
            $item = Join-Path $temporaryDirectory $name
            if (Test-Path -LiteralPath $item) { Remove-Item -LiteralPath $item -Force }
        }
        Remove-Item -LiteralPath $temporaryDirectory -Force
    }
}
