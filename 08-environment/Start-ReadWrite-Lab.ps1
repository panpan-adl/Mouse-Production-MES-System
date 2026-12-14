param([int]$BackendPort=8086)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$config=Get-Content (Join-Path $PSScriptRoot 'config.local.json') -Raw | ConvertFrom-Json
$runtime=Join-Path $root '.runtime\readwrite'
$state=Get-Content (Join-Path $runtime 'state.json') -Raw | ConvertFrom-Json
if($state.removed){throw 'This experimental deployment was removed. Do not restart it.'}
$probe=[Net.Sockets.TcpClient]::new()
try { if($probe.ConnectAsync('127.0.0.1',$BackendPort).Wait(500) -and $probe.Connected){throw 'Backend port occupied; existing application is preserved.'} } catch [System.AggregateException] { } finally {$probe.Dispose()}
& (Join-Path $PSScriptRoot 'Start-ReadWrite-Replica.ps1')
$env:JAVA_HOME=$config.javaHome
& (Join-Path $config.mavenHome 'bin\mvn.cmd') '-q' '-f' (Join-Path $root '01-backend\pom.xml') '-DskipTests' 'package'
if($LASTEXITCODE -ne 0){throw 'Build failed'}
$env:MES_READWRITE_ENABLED='true'
$env:MES_READWRITE_USERNAME='mes_rw_app'
$env:MES_READWRITE_PASSWORD=$state.appPassword
$base='jdbc:mysql://127.0.0.1:{0}/'+$state.database+'?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai&characterEncoding=utf8'
$env:MES_READWRITE_PRIMARY_URL=$base -f $state.sourcePort
$env:MES_READWRITE_REPLICA_URL=$base -f $state.replicaPort
$jar=Join-Path $root '01-backend\target\mouse-mes-1.0.0.jar'
$java=Join-Path $config.javaHome 'bin\java.exe'
$arguments=@('-jar',('"'+$jar+'"'),"--server.port=$BackendPort",'--server.address=127.0.0.1','--mes.scheduling.enabled=false','--mes.face.enabled=false','--mes.knowledge.enabled=false','--spring.data.redis.database=14',('--mes.upload-root='+$runtime.Replace('\','/')+'/uploads'))
$process=Start-Process -FilePath $java -ArgumentList $arguments -WindowStyle Hidden -WorkingDirectory (Join-Path $root '01-backend') -RedirectStandardOutput (Join-Path $runtime 'backend.out') -RedirectStandardError (Join-Path $runtime 'backend.err') -PassThru
@{pid=$process.Id;port=$BackendPort;path=$java;startTicks=$process.StartTime.ToUniversalTime().Ticks}|ConvertTo-Json|Set-Content (Join-Path $runtime 'backend-process.json')
Write-Host "Read/write backend started on $BackendPort; inspect .runtime/readwrite/backend.out for readiness."
