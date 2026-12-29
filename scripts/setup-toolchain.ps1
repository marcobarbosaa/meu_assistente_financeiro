# Baixa e instala o Android SDK e o Gradle em D:\Dev\Ferramentas, conferindo os hashes.
# Pode ser executado de novo: o que já existe é mantido.
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
. "$PSScriptRoot\env.ps1"

$downloads = 'D:\Dev\Instaladores\android-toolchain'
New-Item -ItemType Directory -Force $downloads, $env:ANDROID_HOME, $env:ANDROID_USER_HOME, $env:ANDROID_AVD_HOME | Out-Null

function Get-Verified($url, $file, $hash, $algorithm) {
    if (-not (Test-Path $file)) { curl.exe -fsSL --retry 3 -o $file $url; if ($LASTEXITCODE) { Remove-Item $file -ErrorAction SilentlyContinue; throw "Falha no download: $url" } }
    $actual = (Get-FileHash $file -Algorithm $algorithm).Hash
    if ($actual -ne $hash) { Remove-Item $file; throw "Hash diferente em $file ($algorithm): $actual" }
    "ok $file"
}

if (-not (Test-Path "$env:ANDROID_HOME\cmdline-tools\latest\bin\sdkmanager.bat")) {
    $zip = "$downloads\cmdline-tools.zip"
    Get-Verified 'https://dl.google.com/android/repository/commandlinetools-win-17093898_latest.zip' $zip '967ec3b35648fec8bb5720e2745b04073767a1ce' SHA1
    $tmp = "$downloads\cmdline-extract"
    Expand-Archive $zip $tmp -Force
    New-Item -ItemType Directory -Force "$env:ANDROID_HOME\cmdline-tools" | Out-Null
    Move-Item "$tmp\cmdline-tools" "$env:ANDROID_HOME\cmdline-tools\latest"
}

if (-not (Test-Path 'D:\Dev\Ferramentas\gradle-9.9.4\bin\gradle.bat')) {
    $zip = "$downloads\gradle-9.9.4-bin.zip"
    $sha = 'b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b' # o mesmo do gradle-wrapper.properties
    Get-Verified 'https://services.gradle.org/distributions/gradle-9.9.4-bin.zip' $zip $sha SHA256
    Expand-Archive $zip 'D:\Dev\Ferramentas' -Force
}

# A CLI atual não tem passo de licença separado; --no-metrics evita o envio de métricas.
$ErrorActionPreference = 'Continue'
$android = "$env:ANDROID_HOME\cmdline-tools\latest\bin\android.exe"
& $android --no-metrics --sdk=$env:ANDROID_HOME sdk install platform-tools platforms/android-37.2 build-tools/37.0.0 emulator system-images/android-37.0/google_apis/x86_64 | Where-Object { $_ -notmatch '^\s*\[' }
if ($LASTEXITCODE) { throw "Falha na instalação do SDK: $LASTEXITCODE" }
& $android --no-metrics --sdk=$env:ANDROID_HOME sdk list
