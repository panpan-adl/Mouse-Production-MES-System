$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Use-Environment.ps1')
$script:Task2StateRoot = Join-Path $RuntimeRoot 'task2'
$script:Task2StateFile = Join-Path $Task2StateRoot 'state.json'

function Get-Task2OwnedProcess([string]$Name) {
    $recordFile = Join-Path $RuntimeRoot "$Name.process.json"
    if (-not (Test-Path -LiteralPath $recordFile)) { return $null }
    $record = Get-Content -LiteralPath $recordFile -Raw | ConvertFrom-Json
    $process = Get-Process -Id $record.pid -ErrorAction SilentlyContinue
    if (-not $process) { return $null }
    if ($process.Path -ne $record.path -or $process.StartTime.ToUniversalTime().Ticks -ne [long]$record.startTicks) {
        throw "Process ownership changed for $Name. The recorded PID has been reused."
    }
    if ($Name -eq 'task2-lb-nginx') {
        $state = Read-Task2State
        $runtimePrefix = $state.runtime.Replace('\', '/') + '/'
        $instances = @(Get-CimInstance Win32_Process -Filter "Name='nginx.exe'" | Where-Object {
            $_.ExecutablePath -eq $state.nginxExe -and $_.CommandLine.Contains($runtimePrefix)
        })
        $instanceIds = @($instances | ForEach-Object { $_.ProcessId })
        $masters = @($instances | Where-Object { $_.ParentProcessId -notin $instanceIds })
        if ($masters.Count -ne 1 -or $masters[0].ProcessId -ne $process.Id) {
            throw 'Nginx master ownership mismatch or duplicate masters. Stop duplicate project instances before switching strategies.'
        }
        $listener = Get-NetTCPConnection -State Listen -LocalPort 8090 -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($listener -and $listener.OwningProcess -notin $instanceIds) {
            throw 'Port 8090 belongs to a different Nginx instance.'
        }
    }
    return $process
}

function Stop-Task2OwnedProcess([string]$Name) {
    $process = Get-Task2OwnedProcess $Name
    if ($process) {
        Stop-Process -Id $process.Id -ErrorAction Stop
        Wait-Process -Id $process.Id -Timeout 15 -ErrorAction SilentlyContinue
    }
}

function Get-Task2SourceHash {
    $backend = Join-Path $ProjectRoot '01-backend'
    $inputs = @(Get-Item -LiteralPath (Join-Path $backend 'pom.xml')) +
        @(Get-ChildItem -LiteralPath (Join-Path $backend 'src\main') -Recurse -File)
    $fingerprints = foreach ($file in ($inputs | Sort-Object FullName)) {
        $file.FullName.Substring($backend.Length) + ':' + (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash
    }
    $sha = [Security.Cryptography.SHA256]::Create()
    try { return [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes(($fingerprints -join "`n")))).Replace('-', '') }
    finally { $sha.Dispose() }
}

function Get-Task2HttpStatus([string]$Uri) {
    $request = [Net.WebRequest]::Create($Uri)
    $request.Proxy = $null
    $request.Timeout = 5000
    $reply = $null
    try { $reply = $request.GetResponse(); return [int]$reply.StatusCode }
    catch [Net.WebException] {
        $reply = $_.Exception.Response
        if ($null -eq $reply) { return 0 }
        return [int]$reply.StatusCode
    } finally { if ($null -ne $reply) { $reply.Close() } }
}

function Read-Task2State {
    if (-not (Test-Path -LiteralPath $Task2StateFile)) { throw 'Start the task-two environment first.' }
    return Get-Content -LiteralPath $Task2StateFile -Raw | ConvertFrom-Json
}
