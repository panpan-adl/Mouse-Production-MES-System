$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$state=Get-Content (Join-Path $root '.runtime\mysql-replication\state.json') -Raw|ConvertFrom-Json
$config=Get-Content (Join-Path $PSScriptRoot 'config.local.json') -Raw|ConvertFrom-Json
& (Join-Path $PSScriptRoot 'Start-MySQL-Replica.ps1')
$env:MES_READWRITE_ENABLED='true'
$env:MES_READWRITE_USERNAME='mes_app'
$env:MES_READWRITE_PASSWORD=$state.appPassword
$env:MES_READWRITE_PRIMARY_URL='jdbc:mysql://127.0.0.1:3306/mouse_mes_restore?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai&characterEncoding=utf8'
$env:MES_READWRITE_REPLICA_URL='jdbc:mysql://127.0.0.1:3307/mouse_mes_restore?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai&characterEncoding=utf8'
& (Join-Path $PSScriptRoot 'Start-MouseMES.ps1')
