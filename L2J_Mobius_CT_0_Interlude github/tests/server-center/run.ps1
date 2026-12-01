$ErrorActionPreference = 'Stop'
$sourceRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$repoRoot = Split-Path -Parent $sourceRoot
$output = Join-Path $repoRoot 'build/server-center-tests'
$probe = Join-Path $output 'probe'
New-Item -ItemType Directory -Force -Path $probe | Out-Null

# Inspect the patch input list without running pack assembly or touching a player install.
$packTokens = $null
$packErrors = $null
$packAst = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $sourceRoot 'dist/launcher/build-pack.ps1'), [ref]$packTokens, [ref]$packErrors)
if ($packErrors.Count -gt 0) { throw 'Pack builder has PowerShell syntax errors' }
$patchAssignment = $packAst.FindAll({ param($node) $node -is [System.Management.Automation.Language.AssignmentStatementAst] -and $node.Left.Extent.Text -eq '$entries' -and $node.Right.Extent.Text -match 'GameServer.jar' }, $true)
if ($patchAssignment.Count -ne 1 -or $patchAssignment[0].Right.Extent.Text -notmatch 'LoginServer.jar') { throw 'Incremental patch must contain both server JARs' }
Write-Output 'PASS: Incremental patch includes both server JARs'

& javac -encoding UTF-8 -d $probe (Join-Path $sourceRoot 'java/org/l2jmobius/commons/ui/ServerCenterBridge.java') (Join-Path $PSScriptRoot 'BridgeProbe.java')
if ($LASTEXITCODE -ne 0) { throw 'Java probe compilation failed' }

foreach ($mode in @('disabled', 'enabled', 'early', 'rotate')) {
    $fixture = Join-Path $output ($mode + '-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $fixture | Out-Null
    Push-Location $fixture
    try {
        $javaArgs = @('-cp', $probe, 'BridgeProbe')
        if ($mode -ne 'disabled') { $javaArgs = @('-Dlivingworld.serverCenter=true') + $javaArgs }
        if ($mode -in @('early', 'rotate')) { $javaArgs += $mode }
        & java @javaArgs
        if ($LASTEXITCODE -ne 0) { throw "Java bridge probe failed: $mode" }
        if ($mode -eq 'disabled') {
            if (Test-Path 'log') { throw 'Disabled bridge wrote files' }
        } else {
            $rows = @(Get-Content 'log/server-center.0.jsonl' | ForEach-Object { $_ | ConvertFrom-Json })
            $metrics = Get-Content 'log/server-center.json' | ConvertFrom-Json
            if ($metrics.players -ne 3 -or $metrics.livingBots -ne 17 -or $metrics.startedMs -le 0 -or -not $metrics.ready) { throw 'Invalid bridge metrics' }
            if ($mode -eq 'enabled') {
                if ($rows.Count -ne 3) { throw 'JUL console output duplicated or logs missing' }
                if ($rows[0].level -ne 'WARN' -or $rows[0].message -notmatch 'IllegalStateException') { throw 'Warning severity or stack trace lost' }
                if ($rows[1].message -ne "Split UTF-8: $([char]0x8865)$([char]0x7ed9)") { throw 'UTF-8 stdout lost' }
                if ($rows[2].level -ne 'ERROR') { throw 'stderr severity lost' }
            } elseif ($mode -eq 'early') {
                if ($rows.Count -ne 5 -or $rows[0].message -ne 'Early startup failure' -or $rows[0].level -ne 'ERROR' -or $rows[2].level -ne 'WARN') { throw 'Early errors or post-config logs lost' }
                if ($rows[1].message -ne 'Config update: early info' -or $rows[1].level -ne 'INFO') { throw 'Early JUL info shown as an error' }
            } else {
                $files = @(Get-ChildItem 'log/server-center.*.jsonl')
                if ($files.Count -ne 2 -or ($files | Where-Object Length -gt (4MB + 40KB))) { throw 'Journal retention is not bounded' }
                if ($rows[-1].message -notmatch '^1099:') { throw 'Latest logs lost during rotation' }
            }
        }
        Write-Output "PASS: Java bridge $mode"
    } finally { Pop-Location }
}

& dotnet run --project (Join-Path $PSScriptRoot 'ServerCenterTests.csproj') -c Release "-p:BaseOutputPath=$output/native/bin/" "-p:BaseIntermediateOutputPath=$output/native/obj/" -p:NuGetAudit=false -- (Join-Path $output 'preview') $probe
if ($LASTEXITCODE -ne 0) { throw 'Native server-center regression checks failed' }
