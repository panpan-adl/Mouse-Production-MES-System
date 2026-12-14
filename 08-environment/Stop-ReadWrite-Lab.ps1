$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$file=Join-Path $root '.runtime\readwrite\backend-process.json'
if(-not(Test-Path $file)){Write-Host 'No recorded read/write backend';return}
$record=Get-Content $file -Raw|ConvertFrom-Json
$process=Get-Process -Id $record.pid -ErrorAction SilentlyContinue
if($process){
    if($process.Path -ne $record.path -or $process.StartTime.ToUniversalTime().Ticks -ne [long]$record.startTicks){throw 'PID ownership changed; refusing stop'}
    Stop-Process -Id $process.Id
    Write-Host 'Read/write backend stopped; MySQL primary and replica are retained.'
}
