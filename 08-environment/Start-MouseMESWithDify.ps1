param(
    [switch]$SkipBuild,
    [string]$ArtifactName = 'mouse-mes-merged-1.0.0',
    [string]$SourceProject = (Join-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) 'Mouse-Production-MES-System')
)

$ErrorActionPreference = 'Stop'
$localDify = Join-Path $PSScriptRoot 'dify.local.json'
if (-not (Test-Path -LiteralPath $localDify)) {
    $localDify = Join-Path $SourceProject '08-environment/dify.local.json'
}
if (Test-Path -LiteralPath $localDify) {
    try { $dify = Get-Content -LiteralPath $localDify -Raw -Encoding UTF8 | ConvertFrom-Json }
    catch { throw 'Cannot read dify.local.json. Check its JSON syntax.' }
    foreach ($entry in @(@('demoApiKey', 'MES_DIFY_API_KEY'), @('productionApiKey', 'MES_DIFY_PRODUCTION_API_KEY'))) {
        $value = $dify.($entry[0])
        if ($null -ne $value -and $value -isnot [string]) { throw 'Dify API keys must be strings.' }
        if (-not [Environment]::GetEnvironmentVariable($entry[1]) -and -not [string]::IsNullOrWhiteSpace($value)) {
            [Environment]::SetEnvironmentVariable($entry[1], $value.Trim(), 'Process')
        }
    }
}
if (-not $env:MES_DIFY_API_KEY -and -not $env:MES_DIFY_PRODUCTION_API_KEY) {
    throw 'Configure a Dify API key in dify.local.json or the process environment.'
}

$knowledgeConfig = Join-Path $PSScriptRoot 'knowledge.local.json'
if (-not (Test-Path -LiteralPath $knowledgeConfig)) {
    $knowledgeConfig = Join-Path $SourceProject '08-environment/knowledge.local.json'
}
. (Join-Path $PSScriptRoot 'Use-Knowledge-Ark.ps1') -ConfigPath $knowledgeConfig -NoPrompt

$neoPasswordFile = Join-Path $SourceProject '.runtime/knowledge-integration/neo4j-password.txt'
if (Test-Path -LiteralPath $neoPasswordFile) {
    if (-not $env:MES_KNOWLEDGE_NEO4J_URL) { $env:MES_KNOWLEDGE_NEO4J_URL = 'http://127.0.0.1:17474' }
    if (-not $env:MES_KNOWLEDGE_NEO4J_PASSWORD) {
        $env:MES_KNOWLEDGE_NEO4J_PASSWORD = (Get-Content -LiteralPath $neoPasswordFile -Raw).Trim()
    }
}

& (Join-Path $PSScriptRoot 'Start-Task2.ps1') -SkipBuild:$SkipBuild -ArtifactName $ArtifactName
Write-Host 'Dify OP30 quality inspection: http://127.0.0.1:5176/dify-op30'
