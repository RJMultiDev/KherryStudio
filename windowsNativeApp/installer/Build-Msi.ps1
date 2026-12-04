param(
    [Parameter(Mandatory)][string]$Payload,
    [Parameter(Mandatory)][string]$Version,
    [Parameter(Mandatory)][string]$Output,
    [Parameter(Mandatory)][string]$WorkDirectory
)

$ErrorActionPreference = 'Stop'

$exe = Join-Path $Payload KherryStudio.exe
$binary = [IO.File]::ReadAllBytes($exe)
$pe = [BitConverter]::ToInt32($binary, 0x3c)
$optional = $pe + 24
if ([BitConverter]::ToUInt32($binary, $pe) -ne 0x4550 -or
    [BitConverter]::ToUInt16($binary, $pe + 4) -ne 0x8664 -or
    [BitConverter]::ToUInt16($binary, $optional) -ne 0x20b -or
    [BitConverter]::ToUInt16($binary, $optional + 68) -ne 2) {
    throw 'The package requires a Windows x64 GUI release executable'
}

function Get-WixTool([string]$Name) {
    if ($env:WIX) {
        $tool = Join-Path $env:WIX "bin/$Name.exe"
        if (Test-Path -LiteralPath $tool -PathType Leaf) { return $tool }
    }
    return (Get-Command "$Name.exe" -CommandType Application -ErrorAction Stop).Source
}

$candle = Get-WixTool candle
$light = Get-WixTool light
New-Item -ItemType Directory -Force $Output, $WorkDirectory | Out-Null
$object = Join-Path $WorkDirectory KherryStudio.wixobj
$msi = Join-Path $Output "KherryStudio-Windows-x64-Native-$Version.msi"
& $candle -nologo -arch x64 "-dPayload=$Payload" "-dAppVersion=$Version" -out $object "$PSScriptRoot/KherryStudio.wxs"
if ($LASTEXITCODE -ne 0) { throw "WiX compiler failed with exit code $LASTEXITCODE" }
& $light -nologo -spdb -out $msi $object
if ($LASTEXITCODE -ne 0) { throw "WiX linker failed with exit code $LASTEXITCODE" }
