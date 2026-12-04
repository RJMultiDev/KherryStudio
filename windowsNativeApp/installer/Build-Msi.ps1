param(
    [Parameter(Mandatory)][string]$Payload,
    [Parameter(Mandatory)][string]$Version,
    [Parameter(Mandatory)][string]$Output,
    [Parameter(Mandatory)][string]$WorkDirectory
)

$ErrorActionPreference = 'Stop'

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
