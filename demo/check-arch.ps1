#Requires -Version 5.1
<#
.SYNOPSIS
    Dolphin architecture rule gate (D6).

.DESCRIPTION
    Zero-dependency, package/module level dependency checks over src/main/java.
    The gate is intentionally script-based: the offline local .m2 has no
    com.tngtech (ArchUnit), so we do not add a dependency just for this.

    Exit codes:
      0 = green  (no violations)
      1 = red    (one or more violations)
      2 = setup  (source tree not found / unexpected error)

    Baseline exceptions are explicit and listed below. They document coupling
    that exists today; any *new* violation of the same rule fails the gate.
    That is the "baseline + zero tolerance for new drift" model.

.PARAMETER Root
    Repository root. Defaults to the parent directory of this script.

.EXAMPLE
    pwsh -NoProfile -File demo/check-arch.ps1

.EXAMPLE
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File demo/check-arch.ps1
#>
[CmdletBinding()]
param(
    [string]$Root
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if (-not $Root) {
    $Root = Split-Path -Parent $PSScriptRoot
}

# ---------------------------------------------------------------------------
# Baseline: pre-existing exceptions. Keep this list small and explicit.
# ---------------------------------------------------------------------------

# R1: controllers that already talk to repositories directly (pre-existing).
$baselineRepoImports = @(
    'com/dolphin/ticket/api/TicketTimelineController.java|com.dolphin.ticket.repo.TicketEntity',
    'com/dolphin/ticket/api/TicketTimelineController.java|com.dolphin.ticket.repo.TicketRepository',
    'com/dolphin/im/ApprovalCallbackController.java|com.dolphin.im.repo.ImCallbackRecordEntity'
)

# R7: @Entity classes that already live outside a *repo* package.
$baselineEntityPackages = @(
    'com.dolphin.ticket.infra.audit.AuditLogEntity',
    'com.dolphin.customer.CustomerEntity'
)

# R9: module-level edges that already participate in known cycles.
# New cycles using any edge outside this list fail the gate.
$baselineCycleEdges = @(
    'alert->notify',
    'notify->alert',
    'alert->ticket',
    'ticket->sla',
    'sla->ticket',
    'sla->notify',
    'sla->cluster',
    'ticket->cluster',
    'cluster->ticket',
    'ticket->cloud',
    'cloud->ticket',
    'router->capability',
    'capability->router'
)

# ---------------------------------------------------------------------------
# Parse sources
# ---------------------------------------------------------------------------

$srcRoot = Join-Path $Root 'src/main/java'
if (-not (Test-Path -LiteralPath $srcRoot)) {
    Write-Host "[arch] ERROR: source root not found: $srcRoot" -ForegroundColor Red
    exit 2
}

$srcRoot = (Resolve-Path -LiteralPath $srcRoot).Path
$javaFiles = @(Get-ChildItem -LiteralPath $srcRoot -Recurse -Filter '*.java' -File)

$files = New-Object System.Collections.Generic.List[object]
$imports = New-Object System.Collections.Generic.List[object]

foreach ($f in $javaFiles) {
    $rel = $f.FullName.Substring($srcRoot.Length).TrimStart('\', '/').Replace('\', '/')
    $lines = [System.IO.File]::ReadAllLines($f.FullName)
    $pkg = ''
    for ($i = 0; $i -lt $lines.Length; $i++) {
        $line = $lines[$i]
        if ($line -match '^\s*package\s+([\w.]+)\s*;') {
            $pkg = $Matches[1]
        }
        elseif ($line -match '^\s*import\s+(?:static\s+)?([\w.*]+)\s*;') {
            $imports.Add([pscustomobject]@{
                File    = $rel
                Line    = $i + 1
                Package = $pkg
                Import  = $Matches[1]
            })
        }
    }
    $files.Add([pscustomobject]@{
        File    = $rel
        Package = $pkg
        Name    = [System.IO.Path]::GetFileNameWithoutExtension($f.Name)
        Text    = ($lines -join "`n")
    })
}

$violations = New-Object System.Collections.Generic.List[object]

function Add-Violation {
    param(
        [string]$Rule,
        [string]$File,
        [int]$Line,
        [string]$Message
    )
    $violations.Add([pscustomobject]@{
        Rule    = $Rule
        File    = $File
        Line    = $Line
        Message = $Message
    })
}

$controllerFiles = @{}
foreach ($f in $files) {
    if ($f.Text -match '@RestController\b') {
        $controllerFiles[$f.File] = $true
    }
}

# ---------------------------------------------------------------------------
# R1: controllers must not import repository classes directly.
# ---------------------------------------------------------------------------
$repoImportPattern = '^com\.dolphin\.[\w.]+\.repo\.'
foreach ($imp in $imports) {
    if (-not $controllerFiles.ContainsKey($imp.File)) { continue }
    if ($imp.Import -notmatch $repoImportPattern) { continue }

    $key = "$($imp.File)|$($imp.Import)"
    if ($baselineRepoImports -contains $key) { continue }

    Add-Violation 'R1' $imp.File $imp.Line `
        "controller imports repository directly: $($imp.Import) (route through a service instead)"
}

# ---------------------------------------------------------------------------
# R2: repository package must not depend on application/API layers.
# ---------------------------------------------------------------------------
$forbiddenForRepo = @(
    'com.dolphin.ticket.service.',
    'com.dolphin.ticket.api.',
    'com.dolphin.ticket.orchestration.',
    'com.dolphin.ticket.agent.',
    'com.dolphin.web.',
    'com.dolphin.capability.',
    'com.dolphin.router.'
)
foreach ($imp in $imports) {
    if ($imp.Package -notmatch '(^|\.)repo(\.|$)') { continue }
    foreach ($prefix in $forbiddenForRepo) {
        if ($imp.Import.StartsWith($prefix)) {
            Add-Violation 'R2' $imp.File $imp.Line `
                "repository package depends on an upper layer: $($imp.Import)"
        }
    }
}

# ---------------------------------------------------------------------------
# R3: agents must not reach into repositories/services/API directly.
# ---------------------------------------------------------------------------
$forbiddenForAgent = @(
    'com.dolphin.ticket.repo.',
    'com.dolphin.ticket.service.',
    'com.dolphin.ticket.api.',
    'com.dolphin.web.'
)
foreach ($imp in $imports) {
    if ($imp.Package -notmatch '^com\.dolphin\.ticket\.agent($|\.)') { continue }
    foreach ($prefix in $forbiddenForAgent) {
        if ($imp.Import.StartsWith($prefix)) {
            Add-Violation 'R3' $imp.File $imp.Line `
                "agent depends on a non-agent layer: $($imp.Import) (use tool/action instead)"
        }
    }
}

# ---------------------------------------------------------------------------
# R4: offline stubs must not leak into business packages.
# ---------------------------------------------------------------------------
foreach ($imp in $imports) {
    if ($imp.Import -notmatch '^com\.dolphin\.ticket\.offline\.') { continue }
    if ($imp.Package -match '^com\.dolphin\.ticket\.offline($|\.)') { continue }
    Add-Violation 'R4' $imp.File $imp.Line `
        "business code imports an offline stub: $($imp.Import)"
}

# ---------------------------------------------------------------------------
# R5: production sources must not import test sources.
# ---------------------------------------------------------------------------
foreach ($imp in $imports) {
    if ($imp.Import -match '^com\.dolphin\.test(\.|$)') {
        Add-Violation 'R5' $imp.File $imp.Line `
            "main source imports test code: $($imp.Import)"
    }
}

# ---------------------------------------------------------------------------
# R6: infra must not depend on service/API/orchestration.
# ---------------------------------------------------------------------------
$forbiddenForInfra = @(
    'com.dolphin.ticket.service.',
    'com.dolphin.ticket.api.',
    'com.dolphin.ticket.orchestration.'
)
foreach ($imp in $imports) {
    if ($imp.Package -notmatch '^com\.dolphin\.ticket\.infra($|\.)') { continue }
    foreach ($prefix in $forbiddenForInfra) {
        if ($imp.Import.StartsWith($prefix)) {
            Add-Violation 'R6' $imp.File $imp.Line `
                "infra depends on an upper layer: $($imp.Import)"
        }
    }
}

# ---------------------------------------------------------------------------
# R7: @Entity classes must live in a *repo* package.
# ---------------------------------------------------------------------------
foreach ($f in $files) {
    if ($f.Text -notmatch '@Entity\b') { continue }
    if ($f.Package -match '(^|\.)repo(\.|$)') { continue }

    $fqcn = if ($f.Package) { "$($f.Package).$($f.Name)" } else { $f.Name }
    if ($baselineEntityPackages -contains $fqcn) { continue }

    Add-Violation 'R7' $f.File 0 `
        "@Entity class outside a repo package: $fqcn"
}

# ---------------------------------------------------------------------------
# R8: @RestController classes must be named *Controller and stay out of
#     service/repo packages.
# ---------------------------------------------------------------------------
foreach ($f in $files) {
    if ($f.Text -notmatch '@RestController\b') { continue }
    if ($f.Name -notmatch 'Controller$') {
        Add-Violation 'R8' $f.File 0 `
            "@RestController class name must end with Controller: $($f.Name)"
    }
    if ($f.Package -match '\.(service|repo)(\.|$)') {
        Add-Violation 'R8' $f.File 0 `
            "@RestController must not live in a service/repo package: $($f.Package)"
    }
}

# ---------------------------------------------------------------------------
# R9: no new module-level dependency cycles.
#     Existing coupled clusters are baselined edge by edge; any cycle that
#     uses an edge outside the baseline fails.
# ---------------------------------------------------------------------------
$moduleEdges = @{}
foreach ($imp in $imports) {
    if ($imp.Import -notmatch '^com\.dolphin\.([a-z0-9]+)\.') { continue }
    $to = $Matches[1]
    if ($imp.Package -notmatch '^com\.dolphin\.([a-z0-9]+)(\.|$)') { continue }
    $from = $Matches[1]
    if ($from -eq $to) { continue }
    $moduleEdges["$from->$to"] = $true
}

$allModules = @()
foreach ($edge in $moduleEdges.Keys) {
    $parts = $edge -split '->'
    $allModules += $parts[0]
    $allModules += $parts[1]
}
$moduleNodes = @($allModules | Sort-Object -Unique)

$adj = @{}
foreach ($m in $moduleNodes) { $adj[$m] = @() }
foreach ($edge in $moduleEdges.Keys) {
    $parts = $edge -split '->'
    $adj[$parts[0]] += $parts[1]
}

$foundCycles = @{}
$maxDepth = [Math]::Max($moduleNodes.Count, 1)

function Visit-Cycle {
    param(
        [string]$Node,
        [string[]]$Path
    )
    foreach ($next in @($adj[$Node])) {
        if ($null -eq $next -or $next -eq '') { continue }
        $idx = [array]::IndexOf($Path, $next)
        if ($idx -ge 0) {
            $cycle = @($Path[$idx..($Path.Count - 1)])
            $edges = @()
            for ($i = 0; $i -lt $cycle.Count; $i++) {
                $a = $cycle[$i]
                $b = if ($i -eq $cycle.Count - 1) { $cycle[0] } else { $cycle[$i + 1] }
                $edges += "$a->$b"
            }
            $signature = ($edges | Sort-Object) -join ';'
            if (-not $foundCycles.ContainsKey($signature)) {
                $foundCycles[$signature] = $cycle
            }
        }
        elseif ($Path.Count -lt $maxDepth) {
            Visit-Cycle -Node $next -Path ($Path + $next)
        }
    }
}

foreach ($start in $moduleNodes) {
    Visit-Cycle -Node $start -Path @($start)
}

foreach ($signature in $foundCycles.Keys) {
    $cycle = $foundCycles[$signature]
    $badEdges = @()
    for ($i = 0; $i -lt $cycle.Count; $i++) {
        $a = $cycle[$i]
        $b = if ($i -eq $cycle.Count - 1) { $cycle[0] } else { $cycle[$i + 1] }
        $edge = "$a->$b"
        if ($baselineCycleEdges -notcontains $edge) { $badEdges += $edge }
    }
    if ($badEdges.Count -gt 0) {
        $pathText = ($cycle -join ' -> ') + ' -> ' + $cycle[0]
        Add-Violation 'R9' '(module graph)' 0 `
            "new dependency cycle: $pathText (edge(s) not in baseline: $($badEdges -join ', '))"
    }
}

# ---------------------------------------------------------------------------
# R10: configuration classes must use the Config/Properties suffix.
# ---------------------------------------------------------------------------
foreach ($f in $files) {
    if ($f.Text -notmatch '@Configuration\b' -and $f.Text -notmatch '@ConfigurationProperties\b') { continue }
    if ($f.Name -notmatch '(Config|Properties)$') {
        Add-Violation 'R10' $f.File 0 `
            "configuration class must end with Config/Properties: $($f.Name)"
    }
}

# ---------------------------------------------------------------------------
# Report
# ---------------------------------------------------------------------------

$ruleCount = 10
Write-Host "[arch] Dolphin architecture gate (D6)"
Write-Host "[arch] root    : $Root"
Write-Host "[arch] scanned : $($javaFiles.Count) java files, $($moduleNodes.Count) modules"
Write-Host "[arch] baseline: $($baselineRepoImports.Count) repo-import exceptions, $($baselineEntityPackages.Count) entity exceptions, $($baselineCycleEdges.Count) cycle edges"

if ($violations.Count -eq 0) {
    Write-Host "[arch] PASS: $ruleCount rules, 0 violations" -ForegroundColor Green
    exit 0
}

Write-Host "[arch] FAIL: $($violations.Count) violation(s)" -ForegroundColor Red
foreach ($v in $violations) {
    $location = if ($v.Line -gt 0) { "$($v.File):$($v.Line)" } else { $v.File }
    Write-Host ("  [{0}] {1}  {2}" -f $v.Rule, $location, $v.Message) -ForegroundColor Red
}
exit 1
