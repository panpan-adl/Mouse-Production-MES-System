$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$runtime=Join-Path $root '.runtime\readwrite'
$state=Get-Content (Join-Path $runtime 'state.json') -Raw | ConvertFrom-Json
if($state.removed){throw 'This experimental deployment was removed. Do not restart it.'}
$config=Get-Content (Join-Path $PSScriptRoot 'config.local.json') -Raw | ConvertFrom-Json
$client=Join-Path $config.mysqlHome 'bin\mysql.exe'
$listener=Get-NetTCPConnection -State Listen -LocalPort $state.replicaPort -ErrorAction SilentlyContinue
if(-not $listener){
    $exe=Join-Path $config.mysqlHome 'bin\mysqld.exe'
    Start-Process $exe -ArgumentList ('--defaults-file="'+(Join-Path $runtime 'replica.ini')+'"') -WindowStyle Hidden -WorkingDirectory $runtime -RedirectStandardOutput (Join-Path $runtime 'replica-start.out') -RedirectStandardError (Join-Path $runtime 'replica-start.err')|Out-Null
}
$old=$env:MYSQL_PWD
try{
    $env:MYSQL_PWD=$state.replicaRootPassword
    $ready=$false
    for($i=0;$i -lt 60;$i++){
        $previous=$ErrorActionPreference
        try{$ErrorActionPreference='Continue';$node=& $client '-h127.0.0.1' ('-P'+$state.replicaPort) '-uroot' '-N' '-e' 'SELECT @@server_id' 2>$null;$code=$LASTEXITCODE}finally{$ErrorActionPreference=$previous}
        if($code -eq 0){if("$node" -ne '3307'){throw 'Unexpected replica node identity'};$ready=$true;break}
        Start-Sleep -Seconds 1
    }
    if(-not $ready){throw 'Replica did not become ready; inspect replica.err'}
    & $client '-h127.0.0.1' ('-P'+$state.replicaPort) '-uroot' '-e' 'START REPLICA'
    if($LASTEXITCODE -ne 0){throw 'Could not start replication'}
    $running=$false
    for($i=0;$i -lt 30;$i++){
        $status=& $client '-h127.0.0.1' ('-P'+$state.replicaPort) '-uroot' '-e' 'SHOW REPLICA STATUS\G'
        $status|Set-Content (Join-Path $runtime 'replication-status.txt')
        if(($status -match 'Replica_IO_Running: Yes') -and ($status -match 'Replica_SQL_Running: Yes')){$running=$true;break}
        Start-Sleep -Seconds 1
    }
    if(-not $running){throw 'Replication unhealthy; inspect replication-status.txt'}
    Write-Host 'Replica 3307 ready; replication IO/SQL threads running.'
}finally{$env:MYSQL_PWD=$old}
