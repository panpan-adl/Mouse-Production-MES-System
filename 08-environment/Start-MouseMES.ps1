param([switch]$SkipBuild, [int]$BackendPort = 8080, [int]$FrontendPort = 5173, [string]$ProcessPrefix = '', [string]$ArtifactName = 'mouse-mes-1.0.0')
. (Join-Path $PSScriptRoot 'Use-Environment.ps1')
foreach ($exe in @($JavaExe, $MavenCmd, $NodeExe, $NpmCmd, $LocalConfig.redisExe)) {
    if (-not (Test-Path -LiteralPath $exe)) { throw "Program not found: $exe" }
}
if (-not (Test-LocalPort 3306)) {
    if (-not (Test-Path -LiteralPath $LocalConfig.mysqlConfig)) { throw 'Configured MySQL ini file does not exist.' }
    $mysqlExe = Join-Path $LocalConfig.mysqlHome 'bin\mysqld.exe'
    Start-Process -FilePath $mysqlExe -ArgumentList @("--defaults-file=`"$($LocalConfig.mysqlConfig)`"", '--bind-address=127.0.0.1', '--mysqlx-bind-address=127.0.0.1', '--console') -WindowStyle Hidden -WorkingDirectory $RuntimeRoot -RedirectStandardOutput (Join-Path $LogRoot 'mysql.stdout.log') -RedirectStandardError (Join-Path $LogRoot 'mysql.stderr.log') | Out-Null
    Wait-LocalPort 3306
    Write-Host 'MySQL started using the existing data directory.'
} else { Write-Host 'MySQL: port 3306 is already listening.' }
if (-not (Test-LocalPort 6379)) {
    # The Windows Redis build cannot reliably read non-ASCII paths in redis.conf.
    $redisDir = if ($LocalConfig.redisData) { [string]$LocalConfig.redisData } else { Join-Path $RuntimeRoot 'redis' }
    New-Item -ItemType Directory -Path $redisDir -Force | Out-Null
    $redisConfig = Join-Path $redisDir 'redis.conf'
    $redisDataPath = $redisDir.Replace('\', '/')
    @"
bind 127.0.0.1
protected-mode yes
port 6379
dir "$redisDataPath"
dbfilename mouse-mes.rdb
appendonly yes
appendfilename mouse-mes.aof
save 900 1
save 300 10
loglevel notice
"@ | Set-Content -LiteralPath $redisConfig -Encoding ASCII
    Start-Process -FilePath $LocalConfig.redisExe -ArgumentList "`"$redisConfig`"" -WindowStyle Hidden -WorkingDirectory $redisDir -RedirectStandardOutput (Join-Path $LogRoot 'redis.stdout.log') -RedirectStandardError (Join-Path $LogRoot 'redis.stderr.log') | Out-Null
    Wait-LocalPort 6379
    Save-OwnedProcess 'redis' 6379
}
$pong = & $LocalConfig.redisCli -h 127.0.0.1 -p 6379 ping
if ($LASTEXITCODE -ne 0 -or $pong -ne 'PONG') { throw 'Redis PING failed. Check authentication and port ownership.' }
Write-Host 'Redis: PONG'
$backendDir = Join-Path $ProjectRoot '01-backend'
$frontendDir = Join-Path $ProjectRoot '02-frontend-web'
$jar = Join-Path $backendDir "target\$ArtifactName.jar"
$buildNeeded = -not $SkipBuild -or -not (Test-Path -LiteralPath $jar)
if (-not $buildNeeded) {
    $jarWrittenAt = (Get-Item -LiteralPath $jar).LastWriteTimeUtc
    $inputs = @(Get-Item -LiteralPath (Join-Path $backendDir 'pom.xml')) +
        @(Get-ChildItem -LiteralPath (Join-Path $backendDir 'src\main') -Recurse -File)
    $buildNeeded = [bool]($inputs | Where-Object { $_.LastWriteTimeUtc -gt $jarWrittenAt } | Select-Object -First 1)
    if ($buildNeeded) { Write-Host 'Backend source changed. Building the current version.' }
}
if ($buildNeeded) {
    Push-Location $backendDir
    try {
        & $MavenCmd "-Duser.home=$([Environment]::GetFolderPath('UserProfile'))" "-Dmaven.repo.local=$($LocalConfig.mavenRepository)" "-Dmes.artifactName=$ArtifactName" '-Dfile.encoding=UTF-8' '-DskipTests' package
        if ($LASTEXITCODE -ne 0) { throw 'Backend build failed.' }
    } finally { Pop-Location }
}
$vite = Join-Path $frontendDir 'node_modules\vite\bin\vite.js'
if (-not (Test-Path -LiteralPath $vite)) {
    Push-Location $frontendDir
    try {
        & $NpmCmd ci --prefer-offline --no-audit --no-fund --cache (Join-Path $RuntimeRoot 'npm-cache') --fetch-retries=1 --fetch-timeout=30000
        if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency installation failed.' }
    } finally { Pop-Location }
}
if (Test-LocalPort $BackendPort) {
    $listener = Get-NetTCPConnection -State Listen -LocalPort $BackendPort | Select-Object -First 1
    $running = Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)"
    if (-not $running -or -not $running.CommandLine -or
        $running.CommandLine.IndexOf($jar, [StringComparison]::OrdinalIgnoreCase) -lt 0) {
        throw "Port $BackendPort is running a different backend. Restart it with $ArtifactName."
    }
    if ($running.CreationDate.ToUniversalTime() -lt (Get-Item -LiteralPath $jar).LastWriteTimeUtc) {
        throw "Port $BackendPort is running an older build. Restart it with $ArtifactName."
    }
} else {
    $backendProcess = Start-Process -FilePath $JavaExe -ArgumentList @('-Dfile.encoding=UTF-8', '-jar', "`"$jar`"", "--server.port=$BackendPort", '--server.address=127.0.0.1', '--spring.data.redis.host=127.0.0.1') -WindowStyle Hidden -WorkingDirectory $backendDir -RedirectStandardOutput (Join-Path $LogRoot ($ProcessPrefix+'backend.stdout.log')) -RedirectStandardError (Join-Path $LogRoot ($ProcessPrefix+'backend.stderr.log')) -PassThru
    Wait-LocalPort $BackendPort 60
    Save-OwnedProcess ($ProcessPrefix+'backend') $BackendPort $backendProcess.Id
}
$faceConfig = Join-Path $backendDir 'config\application.properties'
$faceEnabled = (Test-Path -LiteralPath $faceConfig) -and
    ([IO.File]::ReadAllText($faceConfig) -match '(?m)^mes\.face\.enabled\s*=\s*true\s*$')
if ($faceEnabled) {
    $faceDir = Join-Path $ProjectRoot '09-face-inference'
    $facePython = Join-Path $faceDir '.venv\Scripts\python.exe'
    $faceModel = Join-Path $faceDir 'models\face_landmarker.task'
    $expectedModelHash = '64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff'
    $modelReady = (Test-Path -LiteralPath $faceModel) -and
        ((Get-FileHash -LiteralPath $faceModel -Algorithm SHA256).Hash.ToLowerInvariant() -eq $expectedModelHash)
    $mediaPipeReady = $false
    if (Test-Path -LiteralPath $facePython) {
        $mediaPipeCheck = "import importlib.util,sys;sys.exit(not bool(importlib.util.find_spec('mediapipe')))"
        & $facePython -c $mediaPipeCheck
        $mediaPipeReady = $LASTEXITCODE -eq 0
    }
    if (-not $modelReady -or -not $mediaPipeReady) {
        & (Join-Path $faceDir 'Setup-Windows.ps1')
        if ($LASTEXITCODE -ne 0) { throw 'Face enrollment environment setup failed.' }
    }
    if (-not (Test-LocalPort 8091)) {
        $faceLauncher = Join-Path $faceDir 'Start-FaceInference.ps1'
        Start-Process -FilePath 'powershell.exe' -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$faceLauncher`"") -WindowStyle Hidden -WorkingDirectory $faceDir -RedirectStandardOutput (Join-Path $LogRoot 'face.stdout.log') -RedirectStandardError (Join-Path $LogRoot 'face.stderr.log') | Out-Null
        Wait-LocalPort 8091 60
        Save-OwnedProcess 'face' 8091
    }
}
$env:VITE_PROXY_TARGET = "http://127.0.0.1:$BackendPort"
if (-not (Test-LocalPort $FrontendPort)) {
    Start-Process -FilePath $NodeExe -ArgumentList @("`"$vite`"", '--host', '127.0.0.1', '--port', "$FrontendPort", '--strictPort') -WindowStyle Hidden -WorkingDirectory $frontendDir -RedirectStandardOutput (Join-Path $LogRoot ($ProcessPrefix+'frontend.stdout.log')) -RedirectStandardError (Join-Path $LogRoot ($ProcessPrefix+'frontend.stderr.log')) | Out-Null
    Wait-LocalPort $FrontendPort
    Save-OwnedProcess ($ProcessPrefix+'frontend') $FrontendPort
}
function Get-MouseMesLocalStatus([string]$Uri) {
    $request = [System.Net.WebRequest]::Create($Uri)
    $request.Proxy = $null
    $request.Timeout = 5000
    $response = $null
    try {
        $response = $request.GetResponse()
        return [int]$response.StatusCode
    } catch [System.Net.WebException] {
        $response = $_.Exception.Response
        if ($null -eq $response) { throw }
        return [int]$response.StatusCode
    } finally {
        if ($null -ne $response) { $response.Close() }
    }
}

$loginUrl = "http://127.0.0.1:$FrontendPort/login"
$deadline = [DateTime]::UtcNow.AddSeconds(40)
do {
    try {
        $status = Get-MouseMesLocalStatus $loginUrl
        if ($status -eq 200) { break }
        $lastFailure = "HTTP $status"
    } catch {
        $lastFailure = $_.Exception.Message
    }
    Start-Sleep -Milliseconds 500
} while ([DateTime]::UtcNow -lt $deadline)
if ($status -ne 200) { throw "Frontend HTTP check failed for $loginUrl ($lastFailure). See $LogRoot" }

$backendStatus = Get-MouseMesLocalStatus "http://127.0.0.1:$BackendPort/api/materials"
if ($backendStatus -eq 200) {
    throw 'Protected API accepted an unauthenticated request. Check test-mode settings.'
}
if ($backendStatus -ne 401) { throw "Backend HTTP check failed (HTTP $backendStatus). See $LogRoot" }
Write-Host ''
Write-Host "MouseMES is ready: http://127.0.0.1:$FrontendPort/login"
Write-Host "Backend artifact: $ArtifactName"
Write-Host "Logs: $LogRoot"
Write-Host 'The original database was preserved. MinIO is optional and is not started.'
