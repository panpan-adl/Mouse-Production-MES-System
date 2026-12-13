. (Join-Path $PSScriptRoot 'Task2-Common.ps1')
$config = Join-Path $ProjectRoot '01-backend\config\application.properties'
$enabled = (Test-Path -LiteralPath $config) -and
    ([IO.File]::ReadAllText($config) -match '(?m)^mes\.face\.enabled\s*=\s*true\s*$')
if (-not $enabled) { Write-Host 'Face enrollment is disabled in local configuration.'; return }
if (-not (Test-LocalPort 8091)) {
    $launcher = Join-Path $ProjectRoot '09-face-inference\Start-FaceInference.ps1'
    Start-Process -FilePath 'powershell.exe' -ArgumentList @('-NoProfile','-ExecutionPolicy','Bypass','-File',"`"$launcher`"") -WindowStyle Hidden -WorkingDirectory (Split-Path $launcher -Parent) -RedirectStandardOutput (Join-Path $LogRoot 'face.stdout.log') -RedirectStandardError (Join-Path $LogRoot 'face.stderr.log') | Out-Null
    Wait-LocalPort 8091 90
    Save-OwnedProcess 'face' 8091
}
if ((Get-Task2HttpStatus 'http://127.0.0.1:8091/health') -ne 200) { throw 'Face inference health check failed. See .runtime/logs/face.stderr.log.' }
Write-Host 'Face inference ready on 127.0.0.1:8091.'
