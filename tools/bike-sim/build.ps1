[CmdletBinding(DefaultParameterSetName='Launch')]
param(
    [Parameter(ParameterSetName='Launch')][switch]$Launch,
    [Parameter(ParameterSetName='Test')][switch]$Test
)

$ErrorActionPreference = 'Stop'
$out = [IO.Path]::GetFullPath("$PSScriptRoot\..\..\build\bike-sim")
$target = if ($Test) { 'BikeSim.Checks.exe' } else { 'BikeSim.exe' }
$exe = Join-Path $out $target
if ($Launch) {
    $open = Get-Process -Name BikeSim -ErrorAction SilentlyContinue | Where-Object { $_.Path -eq $exe }
    if ($open) {
        $null = (New-Object -ComObject WScript.Shell).AppActivate($open[0].Id)
        return
    }
}
$framework = "$env:windir\Microsoft.NET\Framework64\v4.0.30319"
$gac = "$env:windir\Microsoft.NET\assembly\GAC_MSIL"
$refs = @('System.Xaml.dll', "$framework\WPF\WindowsBase.dll", "$framework\WPF\PresentationCore.dll", "$framework\WPF\PresentationFramework.dll")
foreach ($name in 'System.Runtime', 'System.Runtime.InteropServices.WindowsRuntime') {
    $refs += (Get-ChildItem "$gac\$name\*\$name.dll" | Select-Object -First 1).FullName
}
foreach ($name in 'Foundation', 'Devices', 'Storage', 'System') {
    $refs += "$env:windir\System32\WinMetadata\Windows.$name.winmd"
}
New-Item -ItemType Directory -Force -Path $out | Out-Null
$references = $refs | ForEach-Object { "/reference:$_" }
$source = Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.cs'
$options = if ($Test) { '/target:exe', '/main:Checks' } else { '/target:winexe' }
if (!$Test) { $source = $source | Where-Object Name -ne 'Checks.cs' }
$layout = Get-Item -LiteralPath "$PSScriptRoot\Dashboard.xaml"
$inputs = @($source) + @($layout, (Get-Item -LiteralPath $PSCommandPath))
if ($Test -or !(Test-Path -LiteralPath $exe) -or ($inputs | Where-Object LastWriteTimeUtc -gt (Get-Item -LiteralPath $exe).LastWriteTimeUtc)) {
    & "$framework\csc.exe" /nologo /codepage:65001 /platform:x64 /optimize+ $options "/out:$exe" "/resource:$($layout.FullName),Dashboard.xaml" $references $source.FullName
    if ($LASTEXITCODE) { exit $LASTEXITCODE }
}
if ($Test) {
    & $exe
    if ($LASTEXITCODE) { exit $LASTEXITCODE }
    Write-Output 'Simulator checks passed.'
}
if ($Launch) { Start-Process -FilePath $exe }
