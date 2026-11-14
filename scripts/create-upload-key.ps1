# Создаёт ключ загрузки для Google Play и файл keystore.properties.
# Запускать САМОМУ в PowerShell из корня проекта:  .\scripts\create-upload-key.ps1
# Пароль вводится здесь и никуда не отправляется. Оба файла исключены из git.

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$jks = Join-Path $root "vibecut-upload.jks"
$props = Join-Path $root "keystore.properties"
$keytool = "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"

if (Test-Path $jks) {
    Write-Host "Ключ уже есть: $jks. Новый не создаю, чтобы не потерять старый." -ForegroundColor Yellow
    exit 1
}

Write-Host "Придумайте пароль не короче 8 символов и сохраните его в менеджере паролей." -ForegroundColor Cyan
$secure = Read-Host "Пароль ключа" -AsSecureString
$secure2 = Read-Host "Повторите пароль" -AsSecureString
$p1 = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
$p2 = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure2))
if ($p1 -ne $p2) { Write-Host "Пароли не совпадают." -ForegroundColor Red; exit 1 }
if ($p1.Length -lt 8) { Write-Host "Пароль короче 8 символов." -ForegroundColor Red; exit 1 }

& $keytool -genkeypair -v -keystore $jks -alias upload -keyalg RSA -keysize 2048 -validity 10000 `
    -storepass $p1 -keypass $p1 -dname "CN=VibeCut, O=VibeCut, C=KG"

@"
storeFile=vibecut-upload.jks
storePassword=$p1
keyAlias=upload
keyPassword=$p1
"@ | Set-Content -Path $props -Encoding utf8

Write-Host ""
Write-Host "Готово: $jks и keystore.properties." -ForegroundColor Green
Write-Host "Сделайте копию vibecut-upload.jks и пароля в надёжном месте (облако, флешка)." -ForegroundColor Yellow
Write-Host "Без них нельзя выпускать обновления, пока не запросите сброс ключа в Play Console."
