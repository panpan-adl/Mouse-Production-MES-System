param([ValidateSet('round_robin','least_conn','ip_hash')][string]$Strategy = 'round_robin')
. (Join-Path $PSScriptRoot 'Task2-Common.ps1')
$state = Read-Task2State
$master = Get-Task2OwnedProcess 'task2-lb-nginx'
if (-not $master) { throw 'The task-two Nginx master is not running.' }
$prefix = $state.runtime.Replace('\','/') + '/'
$active = Join-Path $state.runtime 'conf\nginx.conf'
$previous = [IO.File]::ReadAllBytes($active)
Copy-Item -LiteralPath (Join-Path $state.runtime "conf\$Strategy.conf") -Destination $active -Force
& $state.nginxExe '-p' $prefix '-c' 'conf/nginx.conf' '-t'
if ($LASTEXITCODE -ne 0) {
    [IO.File]::WriteAllBytes($active, $previous)
    throw 'Nginx configuration check failed. Previous configuration restored.'
}
& $state.nginxExe '-p' $prefix '-c' 'conf/nginx.conf' '-s' 'reload'
if ($LASTEXITCODE -ne 0) {
    [IO.File]::WriteAllBytes($active, $previous)
    throw 'Nginx reload failed. Previous configuration restored.'
}
$state.strategy = $Strategy
$state | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $Task2StateFile -Encoding UTF8
Write-Host "Load balancing strategy: $Strategy"
