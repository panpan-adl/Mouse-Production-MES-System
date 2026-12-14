$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$runtime=Join-Path $root '.runtime\mysql-replication'
$state=Get-Content (Join-Path $runtime 'state.json') -Raw|ConvertFrom-Json
$config=Get-Content (Join-Path $PSScriptRoot 'config.local.json') -Raw|ConvertFrom-Json
if(-not(Get-NetTCPConnection -LocalPort 3307 -State Listen -ErrorAction SilentlyContinue)){
    Start-Process (Join-Path $config.mysqlHome 'bin\mysqld.exe') -ArgumentList ('--defaults-file="'+(Join-Path $runtime 'replica.ini')+'"') -WindowStyle Hidden -WorkingDirectory $runtime -RedirectStandardOutput (Join-Path $runtime 'replica-start.out') -RedirectStandardError (Join-Path $runtime 'replica-start.err')|Out-Null
}
$old=$env:MYSQL_PWD
try{
 $env:MYSQL_PWD=$state.replicaRootPassword
 $ready=$false
 for($i=0;$i -lt 60;$i++){
  $saved=$ErrorActionPreference
  try{$ErrorActionPreference='Continue';$result=& (Join-Path $config.mysqlHome 'bin\mysql.exe') '-h127.0.0.1' '-P3307' '-uroot' '-N' '-e' 'SELECT @@server_id' 2>$null;$exitCode=$LASTEXITCODE}finally{$ErrorActionPreference=$saved}
  if($exitCode -eq 0){if("$result" -ne '3307'){throw 'Unexpected replica identity'};$ready=$true;break}
  Start-Sleep -Seconds 1
 }
 if(-not $ready){throw 'Replica startup timeout'}
 & (Join-Path $config.mysqlHome 'bin\mysql.exe') '-h127.0.0.1' '-P3307' '-uroot' '-e' 'SHOW REPLICA STATUS\G'
 if($LASTEXITCODE -ne 0){throw 'Replica status query failed'}
}finally{$env:MYSQL_PWD=$old}
