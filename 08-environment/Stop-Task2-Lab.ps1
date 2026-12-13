. (Join-Path $PSScriptRoot 'Task2-Common.ps1')
if (Test-Path -LiteralPath $Task2StateFile) {
    $state = Read-Task2State
    $master = Get-Task2OwnedProcess 'task2-lb-nginx'
    if ($master) {
        & $state.nginxExe '-p' ($state.runtime.Replace('\','/')+'/') '-c' 'conf/nginx.conf' '-s' 'quit'
        if ($LASTEXITCODE -ne 0) { throw 'Nginx could not be stopped gracefully.' }
        Wait-Process -Id $master.Id -Timeout 15 -ErrorAction SilentlyContinue
    }
}
Stop-Task2OwnedProcess 'task2-lb-a'
Stop-Task2OwnedProcess 'task2-lb-b'
Write-Host 'Task-two Nginx and backend instances stopped.'
