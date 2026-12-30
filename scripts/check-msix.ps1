<#
Opens the finished Store package and compares it with what it should be. Changes nothing.
The checksum at the end belongs to exactly the file that was checked.
#>
param([string]$Package = 'dist\store\Duovaaz-store-unsigned.msix')
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

$root = Split-Path $PSScriptRoot -Parent
$wanted = Import-PowerShellDataFile (Join-Path $root 'packaging\msix\identity.psd1')
$file = Get-Item $Package
$zip = [IO.Compression.ZipFile]::OpenRead($file.FullName)
try {
    $names = @($zip.Entries | ForEach-Object { [Uri]::UnescapeDataString($_.FullName) })
    function Read-Xml([string]$Name) {
        $entry = $zip.GetEntry($Name)
        if (-not $entry) { throw "$Name is missing." }
        $reader = New-Object IO.StreamReader $entry.Open()
        try { [xml]$reader.ReadToEnd() } finally { $reader.Dispose() }
    }
    $manifest = (Read-Xml 'AppxManifest.xml').Package
    $blocks = (Read-Xml 'AppxBlockMap.xml').BlockMap
} finally { $zip.Dispose() }

$problems = @()
function Test-Value([string]$What, $Is, $Should) {
    $good = "$Is" -ceq "$Should"                             # capital letters matter
    Write-Host ("  {0,-5} {1}: {2}" -f $(if ($good) { 'ok' } else { 'WRONG' }), $What, $Is)
    if (-not $good) { $script:problems += "$What should be '$Should'" }
}
Test-Value 'Identity name' $manifest.Identity.Name $wanted.Name
Test-Value 'Publisher' $manifest.Identity.Publisher $wanted.Publisher
Test-Value 'Publisher shown to people' $manifest.Properties.PublisherDisplayName $wanted.PublisherDisplayName
Test-Value 'Name of the app' $manifest.Properties.DisplayName $wanted.DisplayName
Test-Value 'Version' $manifest.Identity.Version $wanted.Version
Test-Value 'Processor' $manifest.Identity.ProcessorArchitecture 'x64'

# Only this kind of Windows, and no other package that would have to be installed first.
Test-Value 'Needs' (@($manifest.Dependencies.ChildNodes | ForEach-Object { "$($_.LocalName) $($_.Name) $($_.MinVersion)" }) -join ', ') `
    'TargetDeviceFamily Windows.Desktop 10.0.19041.0'
Test-Value 'Capabilities' (@($manifest.Capabilities.ChildNodes | Where-Object { $_.NodeType -eq 'Element' } | ForEach-Object { $_.Name }) -join ', ') 'runFullTrust, microphone'
Test-Value 'Extensions' (@($manifest.Extensions.ChildNodes | Where-Object { $_.NodeType -eq 'Element' } | ForEach-Object { $_.Category }) -join ', ') 'windows.firewallRules'
Test-Value 'Kind of checksum inside' $blocks.HashMethod 'http://www.w3.org/2001/04/xmlenc#sha256'

# Microsoft signs the package. Keys, drivers and files for developers have no place in it.
Test-Value 'Files that do not belong here' (@($names | Where-Object {
    $_ -match '\.(pfx|p12|cer|key|jks|pdb|sys|inf|cat|apk)$|^AppxSignature|PocketMic|VBCABLE' }) -join ', ') ''
Test-Value 'Licence texts' (@('LICENSE', 'THIRD_PARTY_NOTICES.md' | Where-Object { $_ -in $names }) -join ', ') 'LICENSE, THIRD_PARTY_NOTICES.md'

if ($problems) { throw "The package is wrong: $($problems -join '; ')." }
Write-Host "Everything is as planned. $($names.Count) files, $($file.Length) bytes."
Write-Host "SHA-256 $((Get-FileHash $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant())  $($file.Name)"
