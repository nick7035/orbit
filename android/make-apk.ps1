param(
    [string]$KeyFile = "$env:USERPROFILE\orbit-android-key\orbit.p12"
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$KeyFile = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($KeyFile)
if ($KeyFile.StartsWith("$root\", [StringComparison]::OrdinalIgnoreCase)) {
    throw '서명 키는 저장소 밖에 보관해 주세요.'
}

$sdk = $env:ANDROID_HOME
if (!$sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (!$sdk) { $sdk = "$env:LOCALAPPDATA\Android\Sdk" }
$signer = Join-Path $sdk 'build-tools\36.0.0\apksigner.bat'
if (!(Test-Path -LiteralPath $signer) -or !(Test-Path -LiteralPath "$sdk\platforms\android-36\android.jar")) {
    throw 'Android Studio의 SDK Manager에서 Android SDK Platform 36과 Build-Tools 36.0.0을 설치해 주세요. 다른 폴더에 설치했다면 ANDROID_HOME을 지정해 주세요.'
}
$env:ANDROID_HOME = $sdk
$links = Join-Path $root 'frontend\public\.well-known\assetlinks.json'
$raw = Get-Content -LiteralPath $links -Encoding UTF8 -Raw
$first = $raw -match '^\s*\[\s*\]\s*$'
$relation = 'delegate_permission/common.handle_all_urls'
$package = 'kr.co.orbitstation.app'
if (!$first) {
    $entries = (ConvertFrom-Json ('{"links":' + $raw + '}')).links
    $entry = $entries[0]
    if ($raw -notmatch '^\s*\[' -or $entries.Count -ne 1 -or
        $entry.relation.Count -ne 1 -or $entry.relation[0] -cne $relation -or
        $entry.target.namespace -cne 'android_app' -or $entry.target.package_name -cne $package -or
        $entry.target.sha256_cert_fingerprints.Count -ne 1) {
        throw 'assetlinks.json의 앱 번호와 지문을 확인해 주세요.'
    }
}

if (!(Test-Path -LiteralPath $KeyFile -PathType Leaf)) {
    if (!$first) { throw '기존 앱에 쓰던 키 파일을 찾아 주세요.' }
    if ((Read-Host "서명 키를 새로 만들까요? ($KeyFile) [y/N]") -ne 'y') { throw '키를 만들지 않았어요.' }
    [IO.Directory]::CreateDirectory((Split-Path -Parent $KeyFile)) | Out-Null
    & keytool.exe -genkeypair -keystore $KeyFile -storetype PKCS12 -alias orbit -keyalg RSA -keysize 4096 -validity 10000 -dname 'CN=Orbit'
    if ($LASTEXITCODE) { throw '서명 키를 만들지 못했어요.' }
}

Push-Location -LiteralPath $PSScriptRoot
$tempDir = Join-Path $env:TEMP ([guid]::NewGuid().ToString())
try {
    $gradle = Get-Content -Encoding UTF8 -LiteralPath 'build.gradle' -Raw
    if ($gradle -notmatch "(?m)^\s*versionName\s*=\s*'([0-9]+(?:\.[0-9]+)*)'") {
        throw 'build.gradle에서 버전 이름을 찾지 못했어요.'
    }
    $name = "Orbit-$($Matches[1]).apk"
    & .\gradlew.bat assembleRelease --no-daemon
    if ($LASTEXITCODE) { throw '앱을 만들지 못했어요.' }

    New-Item -ItemType Directory -Path $tempDir | Out-Null
    $apk = Join-Path $tempDir $name
    & $signer sign --ks $KeyFile --ks-type PKCS12 --out $apk 'build\outputs\apk\release\Orbit-release-unsigned.apk'
    if ($LASTEXITCODE) { throw '서명하지 못했어요. 키와 비밀번호를 확인해 주세요.' }

    $certificate = & $signer verify --print-certs $apk
    if ($LASTEXITCODE) { throw 'APK 서명을 확인하지 못했어요.' }
    $digest = @($certificate -match '^Signer #\d+ certificate SHA-256 digest: [0-9a-f]{64}$')
    if ($digest.Count -ne 1) { throw '서명 지문 하나를 읽을 수 있어야 해요.' }
    $fingerprint = ($digest[0].Split(' ')[-1].ToUpperInvariant() -replace '(..)(?=.)', '$1:')
    if ($first) {
        $statement = [ordered]@{
            relation = @($relation)
            target = [ordered]@{
                namespace = 'android_app'
                package_name = $package
                sha256_cert_fingerprints = @($fingerprint)
            }
        }
        $json = ConvertTo-Json -InputObject @($statement) -Depth 5
        [IO.File]::WriteAllText($links, $json + [Environment]::NewLine, [Text.UTF8Encoding]::new($false))
    } elseif ($entry.target.sha256_cert_fingerprints[0] -cne $fingerprint) {
        throw '서명 지문이 assetlinks.json과 달라요! 배포를 멈췄어요. 기존 키를 확인해 주세요.'
    }
    $dist = Join-Path $PSScriptRoot 'dist'
    [IO.Directory]::CreateDirectory($dist) | Out-Null
    Move-Item -LiteralPath $apk -Destination (Join-Path $dist $name) -Force
    if (!$first) { Invoke-Item -LiteralPath $dist }
} finally {
    Pop-Location
    if (Test-Path -LiteralPath $tempDir) {
        Remove-Item -LiteralPath $tempDir -Recurse -Force
    }
}
if ($first) {
    Write-Host 'assetlinks.json 에 지문을 적었어요. 커밋해서 main 에 올린 뒤에 나눠 주세요' -ForegroundColor Yellow
}
