param(
    [switch]$SkipBuild,
    [string]$ToolsRoot = (Join-Path (Split-Path $PSScriptRoot -Parent) '.runtime\tools'),
    [string]$LabRuntime = (Join-Path (Split-Path $PSScriptRoot -Parent) '.runtime\task2\nginx')
)
. (Join-Path $PSScriptRoot 'Task2-Common.ps1')
if (Test-Path -LiteralPath $Task2StateFile) {
    $previousState = Get-Content -LiteralPath $Task2StateFile -Raw | ConvertFrom-Json
    if ($previousState.retired) { throw 'This acceptance deployment was retired. Configure the formal database and deployment before restarting.' }
}

$startupMutex = [Threading.Mutex]::new($false, 'Local\MouseMES_Task2_Startup')
$startupAcquired = $false
try {
    try { $startupAcquired = $startupMutex.WaitOne(0) }
    catch [Threading.AbandonedMutexException] { $startupAcquired = $true }
    if (-not $startupAcquired) { throw 'Task-two startup is already running. Wait for that startup to finish.' }
$nginxVersion = '1.30.8'
$nginxHome = Join-Path $ToolsRoot "nginx-$nginxVersion"
$nginxExe = Join-Path $nginxHome 'nginx.exe'
foreach ($path in @($ToolsRoot, $LabRuntime)) {
    if (-not [IO.Path]::IsPathRooted($path)) { throw 'Use absolute local tools and runtime paths.' }
    if ($path -match '[^\x20-\x7e]') { throw 'Windows Nginx needs ASCII paths. Override -ToolsRoot and -LabRuntime.' }
}
if (-not (Test-Path -LiteralPath $nginxExe)) {
    $downloads = Join-Path (Split-Path $ToolsRoot -Parent) 'downloads'
    New-Item -ItemType Directory -Path $downloads -Force | Out-Null
    $archive = Join-Path $downloads "nginx-$nginxVersion.zip"
    & curl.exe '-fL' '--connect-timeout' '15' '--max-time' '120' '--retry' '1' '-o' $archive "https://nginx.org/download/nginx-$nginxVersion.zip"
    if ($LASTEXITCODE -ne 0) { throw 'Nginx download failed.' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [IO.Compression.ZipFile]::ExtractToDirectory($archive, $ToolsRoot)
}
New-Item -ItemType Directory -Force -Path $Task2StateRoot, (Join-Path $LabRuntime 'conf'), (Join-Path $LabRuntime 'logs'), (Join-Path $LabRuntime 'www'), (Join-Path $LabRuntime 'temp') | Out-Null

# Reuse the configured MySQL data directory and Redis installation.
if (-not (Test-LocalPort 3306)) {
    $mysqlExe = Join-Path $LocalConfig.mysqlHome 'bin\mysqld.exe'
    Start-Process -FilePath $mysqlExe -ArgumentList @("--defaults-file=`"$($LocalConfig.mysqlConfig)`"", '--bind-address=127.0.0.1', '--mysqlx-bind-address=127.0.0.1', '--console') -WindowStyle Hidden -WorkingDirectory $RuntimeRoot -RedirectStandardOutput (Join-Path $LogRoot 'mysql.stdout.log') -RedirectStandardError (Join-Path $LogRoot 'mysql.stderr.log') | Out-Null
    Wait-LocalPort 3306 60
}
if (-not (Test-LocalPort 6379)) {
    $redisData = if ($LocalConfig.redisData) { [string]$LocalConfig.redisData } else { Join-Path (Split-Path $LocalConfig.redisExe -Parent) 'mouse-mes-data' }
    New-Item -ItemType Directory -Path $redisData -Force | Out-Null
    $redisConfig = Join-Path $redisData 'redis.conf'
    $redisPath = $redisData.Replace('\','/')
    @"
bind 127.0.0.1
protected-mode yes
port 6379
dir "$redisPath"
dbfilename mouse-mes.rdb
appendonly yes
appendfilename mouse-mes.aof
save 900 1
"@ | Set-Content -LiteralPath $redisConfig -Encoding ASCII
    Start-Process -FilePath $LocalConfig.redisExe -ArgumentList "`"$redisConfig`"" -WindowStyle Hidden -WorkingDirectory $redisData -RedirectStandardOutput (Join-Path $LogRoot 'redis.stdout.log') -RedirectStandardError (Join-Path $LogRoot 'redis.stderr.log') | Out-Null
    Wait-LocalPort 6379
    Save-OwnedProcess 'redis' 6379
}
if ((& $LocalConfig.redisCli '-h' '127.0.0.1' '-p' '6379' 'ping') -ne 'PONG') { throw 'Redis is not ready.' }
& (Join-Path $PSScriptRoot 'Start-Task2-Face.ps1')

$backend = Join-Path $ProjectRoot '01-backend'
$jar = Join-Path $backend 'target\mouse-mes-task2-lab.jar'
$sourceHash = Get-Task2SourceHash
$manifestFile = Join-Path $Task2StateRoot 'backend-build.json'
$manifest = if (Test-Path -LiteralPath $manifestFile) { Get-Content -LiteralPath $manifestFile -Raw | ConvertFrom-Json } else { $null }
$needsBuild = -not $SkipBuild -or -not (Test-Path -LiteralPath $jar) -or -not $manifest -or $manifest.sourceHash -ne $sourceHash
if (-not $needsBuild -and $manifest.artifactHash -ne (Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash) { $needsBuild = $true }
if ($needsBuild) {
    Stop-Task2OwnedProcess 'task2-lb-a'
    Stop-Task2OwnedProcess 'task2-lb-b'
    Push-Location $backend
    try {
        & $MavenCmd "-Duser.home=$([Environment]::GetFolderPath('UserProfile'))" "-Dmaven.repo.local=$($LocalConfig.mavenRepository)" '-Dfile.encoding=UTF-8' '-Dmes.artifactName=mouse-mes-task2-lab' '-DskipTests' 'package'
        if ($LASTEXITCODE -ne 0) { throw 'Task-two backend build failed.' }
    } finally { Pop-Location }
    @{ sourceHash = $sourceHash; artifactHash = (Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash } |
        ConvertTo-Json | Set-Content -LiteralPath $manifestFile -Encoding UTF8
}
$frontend = Join-Path $ProjectRoot '02-frontend-web'
Push-Location $frontend
try {
    if (-not (Test-Path -LiteralPath 'node_modules\vite\bin\vite.js')) {
        & $NpmCmd 'ci' '--prefer-offline' '--no-audit' '--no-fund' '--cache' (Join-Path $RuntimeRoot 'npm-cache')
        if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency installation failed.' }
    }
    & $NpmCmd 'run' 'build'
    if ($LASTEXITCODE -ne 0) { throw 'Task-two frontend build failed.' }
} finally { Pop-Location }
Copy-Item -Path (Join-Path $frontend 'dist\*') -Destination (Join-Path $LabRuntime 'www') -Recurse -Force

foreach ($node in @(@{name='task2-lb-a';port=8087;instance='node-a'}, @{name='task2-lb-b';port=8088;instance='node-b'})) {
    if (Test-LocalPort $node.port) {
        $owned = Get-Task2OwnedProcess $node.name
        if (-not $owned) { throw "Port $($node.port) belongs to another process." }
        $actual = Get-NetTCPConnection -State Listen -LocalPort $node.port | Select-Object -First 1
        if ($actual.OwningProcess -ne $owned.Id) { throw 'Backend listener ownership mismatch.' }
    } else {
        Start-Process -FilePath $JavaExe -ArgumentList @('-Xms128m', '-Xmx512m', '-Dfile.encoding=UTF-8', '-jar', "`"$jar`"", '--spring.profiles.active=task2', "--server.port=$($node.port)", '--server.address=127.0.0.1', "--mes.instance-id=$($node.instance)") -WindowStyle Hidden -WorkingDirectory $backend -RedirectStandardOutput (Join-Path $LogRoot "$($node.name).stdout.log") -RedirectStandardError (Join-Path $LogRoot "$($node.name).stderr.log") | Out-Null
        Wait-LocalPort $node.port 60
        Save-OwnedProcess $node.name $node.port
    }
    if ((Get-Task2HttpStatus "http://127.0.0.1:$($node.port)/api/products") -ne 401) { throw 'Backend authentication health check failed.' }
}

$template = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'task2\nginx.conf.template'))
foreach ($strategy in @('round_robin','least_conn','ip_hash')) {
    $directive = if ($strategy -eq 'round_robin') { '' } else { "$strategy;" }
    $config = $template.Replace('{{NGINX_HOME}}',$nginxHome.Replace('\','/')).Replace('{{RUNTIME}}',$LabRuntime.Replace('\','/')).Replace('{{ALGORITHM}}',$directive)
    [IO.File]::WriteAllText((Join-Path $LabRuntime "conf\$strategy.conf"),$config,[Text.UTF8Encoding]::new($false))
}
$state = @{ runtime=$LabRuntime;nginxExe=$nginxExe;strategy='round_robin';url='http://127.0.0.1:8090';ports=@(8087,8088);sourceHash=$sourceHash;artifact=$jar }
$state | ConvertTo-Json | Set-Content -LiteralPath $Task2StateFile -Encoding UTF8
$prefix = $LabRuntime.Replace('\','/') + '/'
if (Test-LocalPort 8090) {
    if (-not (Get-Task2OwnedProcess 'task2-lb-nginx')) { throw 'Port 8090 belongs to another process.' }
    & (Join-Path $PSScriptRoot 'Set-Task2-Balancing.ps1') -Strategy round_robin
} else {
    Copy-Item -LiteralPath (Join-Path $LabRuntime 'conf\round_robin.conf') -Destination (Join-Path $LabRuntime 'conf\nginx.conf') -Force
    & $nginxExe '-p' $prefix '-c' 'conf/nginx.conf' '-t'
    if ($LASTEXITCODE -ne 0) { throw 'Nginx configuration is invalid.' }
    Start-Process -FilePath $nginxExe -ArgumentList @('-p',('"'+$prefix+'"'),'-c','conf/nginx.conf') -WindowStyle Hidden -WorkingDirectory $LabRuntime | Out-Null
    Wait-LocalPort 8090
    $pidFile = Join-Path $LabRuntime 'logs\nginx.pid'
    $masterId = [int]([IO.File]::ReadAllText($pidFile).Trim())
    $master = Get-Process -Id $masterId
    if ($master.Path -ne $nginxExe) { throw 'Unexpected Nginx master process.' }
    @{name='task2-lb-nginx';pid=$master.Id;path=$master.Path;startTicks=$master.StartTime.ToUniversalTime().Ticks} |
        ConvertTo-Json | Set-Content -LiteralPath (Join-Path $RuntimeRoot 'task2-lb-nginx.process.json') -Encoding UTF8
}
if ((Get-Task2HttpStatus 'http://127.0.0.1:8090/login') -ne 200) { throw 'Nginx frontend check failed.' }
Write-Host 'Task two is ready at http://127.0.0.1:8090/login'
Write-Host "Nginx access evidence: $LabRuntime\logs\access.jsonl"
Write-Host "Backend logs: $LogRoot\task2-lb-*.stdout.log"
} finally {
    if ($startupAcquired) { $startupMutex.ReleaseMutex() }
    $startupMutex.Dispose()
}
