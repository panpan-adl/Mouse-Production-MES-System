param(
    [string]$PythonExe = (Join-Path $PSScriptRoot '.venv\Scripts\python.exe'),
    [string]$ModelsHome = $env:MES_FACE_MODELS_HOME
)
$ErrorActionPreference = 'Stop'
if (-not $ModelsHome) { $ModelsHome = Join-Path $env:LOCALAPPDATA 'MouseMES\face-models' }
if (-not [IO.Path]::IsPathRooted($ModelsHome)) { throw 'MES_FACE_MODELS_HOME must be an absolute local path.' }
New-Item -ItemType Directory -Force -Path $ModelsHome | Out-Null
$env:DEEPFACE_HOME = $ModelsHome
$env:PYTHONUTF8 = '1'
$env:PIP_CACHE_DIR = Join-Path $ModelsHome 'pip-cache'
$project = Split-Path -Parent $PSScriptRoot
$config = Join-Path $project '01-backend\config\application.properties'
if (-not $env:MES_FACE_SECRET -and (Test-Path -LiteralPath $config)) {
    $entry = [IO.File]::ReadLines($config) | Where-Object { $_.StartsWith('mes.face.secret=') } | Select-Object -First 1
    if ($entry) { $env:MES_FACE_SECRET = $entry.Substring('mes.face.secret='.Length) }
}
if (!$env:MES_FACE_SECRET -or $env:MES_FACE_SECRET.Length -lt 32) {
    throw 'Set MES_FACE_SECRET or configure mes.face.secret in the local Spring configuration.'
}
if (!(Test-Path -LiteralPath $PythonExe)) {
    throw 'Create 09-face-inference/.venv and install requirements.txt first.'
}
& $PythonExe (Join-Path $PSScriptRoot 'app.py')
exit $LASTEXITCODE
