param([Parameter(Mandatory=$true)][string]$OutDir)
$ErrorActionPreference = 'Stop'
$version = '1.0.3537.50'
$sdk = Join-Path $PSScriptRoot '../build/webview-sdk'
$zip = Join-Path $sdk 'webview.zip'
New-Item -ItemType Directory -Force -Path $OutDir, $sdk | Out-Null
if (!(Test-Path $zip)) {
    Invoke-WebRequest -UseBasicParsing "https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/$version/microsoft.web.webview2.$version.nupkg" -OutFile $zip
}
if ((Get-FileHash $zip).Hash -ne '5EA526BBD728ADDA0DA4D31219267E96460494A427E4894C4E09D9F320F4B9AA') { throw 'WebView2 SDK checksum mismatch' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [IO.Compression.ZipFile]::OpenRead($zip)
try {
    foreach($entry in @('lib/net462/Microsoft.Web.WebView2.Core.dll','lib/net462/Microsoft.Web.WebView2.WinForms.dll','runtimes/win-x64/native/WebView2Loader.dll','LICENSE.txt')) {
        [IO.Compression.ZipFileExtensions]::ExtractToFile($archive.GetEntry($entry), (Join-Path $OutDir (Split-Path $entry -Leaf)), $true)
    }
} finally { $archive.Dispose() }
& "$env:WINDIR/Microsoft.NET/Framework64/v4.0.30319/csc.exe" /nologo /target:winexe /platform:x64 /optimize+ "/out:$OutDir\ChatWindow.exe" "/reference:$OutDir\Microsoft.Web.WebView2.Core.dll" "/reference:$OutDir\Microsoft.Web.WebView2.WinForms.dll" "/resource:$PSScriptRoot\read.js,read.js" "$PSScriptRoot\ChatWindow.cs"
if ($LASTEXITCODE) { throw 'Unable to build ChatWindow' }
