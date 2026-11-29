. (Join-Path $PSScriptRoot 'Task2-Common.ps1')
$env:PIP_CACHE_DIR = Join-Path $Task2StateRoot 'pip-cache'
$dependencies = Join-Path $Task2StateRoot 'python-deps'
$env:PYTHONPATH = $dependencies + [IO.Path]::PathSeparator + $env:PYTHONPATH
& python '-c' 'import bcrypt'
if ($LASTEXITCODE -ne 0) {
    & python '-m' 'pip' 'install' '--target' $dependencies 'bcrypt'
    if ($LASTEXITCODE -ne 0) { throw 'Could not prepare the verification dependency on drive D.' }
}
& python '-X' 'utf8' (Join-Path $ProjectRoot '07-tools-barcodes\verify_task2_lab.py')
if ($LASTEXITCODE -ne 0) { throw 'Task-two live verification failed. See .runtime/task2/verification.json.' }
