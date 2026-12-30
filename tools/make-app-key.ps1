# Creates the key that signs the Android app, and keystore.properties for the build. Run once, by the developer:
#   pwsh -NoProfile -File tools/make-app-key.ps1 C:\LiveRelayKeys
# The password is typed here and goes to two places only: the key itself and keystore.properties (ignored by git).
# Without this key and its password no installed copy can ever be updated, so back both up.
param(
    [Parameter(Mandatory)][string]$Folder,
    [string]$Properties = (Join-Path $PSScriptRoot '..\keystore.properties'),
    [securestring]$Password  # for tests; otherwise it is asked for
)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
New-Item -ItemType Directory -Force $Folder | Out-Null
$Folder = (Resolve-Path $Folder).Path
if (($Folder + '\').StartsWith($repo + '\', 'OrdinalIgnoreCase')) { throw 'Choose a folder outside the repository, so that the key can never be committed.' }
$key = Join-Path $Folder 'liverelay.p12'
if (Test-Path $key) { throw "$key already exists and was not touched." }
if (Test-Path $Properties) { throw "$Properties already exists and was not touched." }
$keytool = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\keytool.exe")) { "$env:JAVA_HOME\bin\keytool.exe" } else { (Get-Command keytool).Source }

function Read-Plain([securestring]$s) { [Net.NetworkCredential]::new('', $s).Password }
# A backslash or a space would be read differently from keystore.properties than from the keyboard.
function Test-Plain([string]$p) { if ($p.Length -lt 8) { 'At least 8 characters, please.' } elseif ($p -notmatch '^[!-\[\]-~]+$') { 'Only letters without accents, digits and signs; no space and no backslash.' } }

if ($Password) { $plain = Read-Plain $Password; $wrong = Test-Plain $plain; if ($wrong) { throw $wrong } }
else {
    Write-Host ''
    Write-Host 'Pilih kata laluan untuk kunci app. Huruf tidak akan nampak penuh semasa menaip; itu normal.' -ForegroundColor Cyan
    while ($true) {
        $plain = Read-Plain (Read-Host 'Kata laluan' -AsSecureString)
        $wrong = Test-Plain $plain; if ($wrong) { Write-Host 'Sekurang-kurangnya 8 huruf atau nombor, tanpa ruang dan tanpa \ .' -ForegroundColor Yellow; continue }
        if ($plain -cne (Read-Plain (Read-Host 'Taip sekali lagi' -AsSecureString))) { Write-Host 'Tidak sama. Cuba lagi.' -ForegroundColor Yellow; continue }
        break
    }
}

# Through the environment of this one process: a password on the command line can be read by other programs.
$env:LIVERELAY_KEY_PASS = $plain
try {
    & $keytool -genkeypair -storetype PKCS12 -keystore $key -alias liverelay -keyalg RSA -keysize 4096 -validity 10950 -dname 'CN=LiveRelay' -storepass:env LIVERELAY_KEY_PASS
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $key)) { throw 'keytool could not make the key.' }
    $lines = "storeFile=$($key.Replace('\', '/'))", "storePassword=$plain", 'keyAlias=liverelay', "keyPassword=$plain"
    Set-Content -LiteralPath $Properties -Value $lines -Encoding ascii
} finally { Remove-Item Env:LIVERELAY_KEY_PASS -ErrorAction SilentlyContinue; $plain = $null }

Write-Host ''
Write-Host "SIAP. Kunci app: $key" -ForegroundColor Green
Write-Host "Sekarang salin folder $Folder ke USB, dan tulis kata laluan itu di tempat yang selamat." -ForegroundColor Green
