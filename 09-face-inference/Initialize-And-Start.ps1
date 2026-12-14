$ErrorActionPreference = 'Stop'
$python = Join-Path $PSScriptRoot '.venv\Scripts\python.exe'
$ready = $false
if (Test-Path -LiteralPath $python) {
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        & $python -c "import cv2, waitress, mediapipe; from deepface import DeepFace"
        $ready = $LASTEXITCODE -eq 0
    } finally { $ErrorActionPreference = $previousPreference }
}
$config = Join-Path (Split-Path $PSScriptRoot -Parent) '01-backend\config\application.properties'
$configReady = (Test-Path $config) -and ([IO.File]::ReadAllText($config) -match '(?m)^mes\.face\.secret\s*=\s*\S+') -and ([IO.File]::ReadAllText($config) -match '(?m)^mes\.face\.key\s*=\s*\S+')
if (-not $ready -or -not $configReady -or -not (Test-Path (Join-Path $PSScriptRoot 'models\face_landmarker.task'))) {
    & (Join-Path $PSScriptRoot 'Setup-Windows.ps1')
    if ($LASTEXITCODE -ne 0) { throw 'Face setup failed. Check Python 3.13, network and dependencies, then retry.' }
}
& (Join-Path $PSScriptRoot 'Start-FaceInference.ps1')
exit $LASTEXITCODE
