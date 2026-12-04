param(
    [Parameter(Mandatory)][string]$Msi,
    [Parameter(Mandatory)][string]$Payload,
    [Parameter(Mandatory)][string]$TestDirectory
)

$ErrorActionPreference = 'Stop'
$msiexec = Join-Path $env:SystemRoot 'System32/msiexec.exe'
$installDir = Join-Path $env:ProgramFiles 'Kherry Studio Native'
$shortcut = Join-Path ([Environment]::GetFolderPath('CommonPrograms')) 'Kherry Studio (Native).lnk'
$exe = Join-Path $installDir KherryStudio.exe
$data = Join-Path $TestDirectory LocalAppData
$database = Join-Path $data 'KherryStudio/studio.db'
New-Item -ItemType Directory -Force $data | Out-Null

function Invoke-Installer([string]$Action, [string]$Log) {
    $arguments = "$Action `"$Msi`" /quiet /norestart /l*v `"$Log`""
    $installer = Start-Process -FilePath $msiexec -ArgumentList $arguments -Wait -PassThru
    if ($installer.ExitCode -notin 0, 3010) {
        if (Test-Path -LiteralPath $Log) { Get-Content -LiteralPath $Log -Tail 90 }
        throw "msiexec $Action exited with code $($installer.ExitCode)"
    }
}

Invoke-Installer /i (Join-Path $TestDirectory install.log)
try {
    if (!(Test-Path -LiteralPath $shortcut -PathType Leaf)) { throw 'The MSI did not install the Start menu shortcut' }
    foreach ($file in Get-ChildItem -LiteralPath $Payload -File -Recurse) {
        $relative = [IO.Path]::GetRelativePath($Payload, $file.FullName)
        $installed = Join-Path $installDir $relative
        if (!(Test-Path -LiteralPath $installed -PathType Leaf) -or
            (Get-FileHash -LiteralPath $installed).Hash -ne (Get-FileHash -LiteralPath $file.FullName).Hash) {
            throw "The MSI did not install the expected $relative"
        }
    }

    $binary = [IO.File]::ReadAllBytes($exe)
    $pe = [BitConverter]::ToInt32($binary, 0x3c)
    $optional = $pe + 24
    if ([BitConverter]::ToUInt32($binary, $pe) -ne 0x4550 -or
        [BitConverter]::ToUInt16($binary, $pe + 4) -ne 0x8664 -or
        [BitConverter]::ToUInt16($binary, $optional) -ne 0x20b -or
        [BitConverter]::ToUInt16($binary, $optional + 68) -ne 2) {
        throw 'The installed executable is not a Windows x64 GUI PE'
    }

    $env:LOCALAPPDATA = $data
    [Environment]::SetEnvironmentVariable('JAVA_HOME', $null)
    [Environment]::SetEnvironmentVariable('JDK_HOME', $null)
    $env:PATH = "$env:SystemRoot\System32;$env:SystemRoot"
    $process = Start-Process -FilePath $exe -WorkingDirectory $installDir -PassThru
    try {
        $deadline = [DateTime]::UtcNow.AddSeconds(45)
        do {
            Start-Sleep -Milliseconds 500
            $process.Refresh()
            if ($process.HasExited) { throw "KherryStudio exited during startup with code $($process.ExitCode)" }
        } until (($process.MainWindowHandle -ne 0 -and (Test-Path -LiteralPath $database)) -or [DateTime]::UtcNow -ge $deadline)
        if ($process.MainWindowHandle -eq 0) { throw 'KherryStudio did not create its main Win32 window' }
        if (!(Test-Path -LiteralPath $database)) { throw 'KherryStudio did not open its Room database' }
        if (!$process.CloseMainWindow()) { throw 'KherryStudio did not accept the Win32 close request' }
        if (!$process.WaitForExit(20000)) { throw 'KherryStudio did not close after saving' }
        if ($process.ExitCode -ne 0) { throw "KherryStudio exited with code $($process.ExitCode)" }
    } finally {
        if (!$process.HasExited) { Stop-Process -Id $process.Id }
    }
} finally {
    Invoke-Installer /x (Join-Path $TestDirectory uninstall.log)
}

if ((Test-Path -LiteralPath $exe) -or (Test-Path -LiteralPath $shortcut)) { throw 'Uninstall left installed files or shortcuts' }
if (!(Test-Path -LiteralPath $database)) { throw 'Uninstall removed the local Room database' }
Write-Host 'Installed the x64 GUI MSI, launched and closed Kherry Studio without Java, and verified uninstall.'
