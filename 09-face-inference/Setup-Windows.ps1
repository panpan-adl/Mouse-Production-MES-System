param([switch]$CheckOnly)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$python = Join-Path $PSScriptRoot '.venv\Scripts\python.exe'
if ($CheckOnly) {
    if (!(Test-Path $python)) { throw 'Run setup first: project Python environment is missing.' }
    & $python -c "import sys; assert sys.version_info[:2] == (3,13); import cv2, waitress, mediapipe; from deepface import DeepFace"
    if ($LASTEXITCODE) { throw 'Local Python environment is invalid. Recreate the project .venv with Setup-Windows.ps1.' }
    & $python -m pip check
    if ($LASTEXITCODE) { throw 'Python dependency check failed.' }
    exit 0
}
if (!(Test-Path $python)) {
    if (-not (Get-Command py -ErrorAction SilentlyContinue)) { throw 'Install Python 3.13 x64 with Python Launcher, then retry setup.' }
    & py -3.13 -m venv (Join-Path $PSScriptRoot '.venv')
    if ($LASTEXITCODE) { throw 'Install Python 3.13 x64 with the Python launcher, then retry.' }
}
& $python -m pip install -r (Join-Path $PSScriptRoot 'requirements.txt')
if ($LASTEXITCODE) { throw 'Dependency installation failed. Retry setup after checking your network.' }
& $python -m pip check
if ($LASTEXITCODE) { throw 'Dependency check failed.' }
$importCheck = "import cv2, waitress; from deepface import DeepFace; print('Face dependencies ready')"
& $python -c $importCheck
if ($LASTEXITCODE) { throw 'Face dependency import failed.' }
& $python (Join-Path $PSScriptRoot 'prepare_enrollment_model.py')
if ($LASTEXITCODE) { throw 'Enrollment landmark model setup failed.' }
$config = Join-Path $root '01-backend\config\application.properties'
New-Item -ItemType Directory -Force (Split-Path $config) | Out-Null
$text = if (Test-Path $config) { [IO.File]::ReadAllText($config) } else { '' }
function New-FaceSecret {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes); return [Convert]::ToBase64String($bytes) }
    finally { $rng.Dispose() }
}
$settings = [ordered]@{
    'mes.face.enabled' = 'true'
    'mes.face.endpoint' = 'http://127.0.0.1:8091'
    'mes.face.secret' = ''
    'mes.face.key' = ''
}
foreach ($name in $settings.Keys) {
    $pattern = '(?m)^' + [regex]::Escape($name) + '\s*=([^\r\n]*)'
    $entry = [regex]::Match($text, $pattern)
    if ($entry.Success) {
        if ($name -eq 'mes.face.enabled') { $text = [regex]::Replace($text, $pattern, 'mes.face.enabled=true') }
        elseif ($entry.Groups[1].Value.Trim() -eq '') { throw "Existing setting $name is empty. Correct it before retrying." }
        continue
    }
    $value = $settings[$name]
    if ($name -in 'mes.face.secret','mes.face.key') { $value = New-FaceSecret }
    $text = $text.TrimEnd() + [Environment]::NewLine + "$name=$value" + [Environment]::NewLine
}
[IO.File]::WriteAllText($config, $text, [Text.UTF8Encoding]::new($false))
Write-Host 'Face setup complete. Run 09-face-inference/Start-FaceInference.ps1, then start Java and the frontend.'
Write-Host 'On a new database, apply 04-database/face_login.sql to your MES database first.'
