# Assisted AI (Claude) was used to build this code
#Requires -Version 5.1
<#
.SYNOPSIS
    Generates the combinatorial test cases of a PICT model for several orders
    (2-way, 3-way, exhaustive) and checks them.

.DESCRIPTION
    For each order the script runs:
        pict <model> /o:<order>      -> <OutDir>\<model>-o<order>.tsv
        pict <model> /o:<order> /s   -> statistics (combinations, generated tests)
    then checks every generated file:
        - header = the parameters of the model, same number of columns on every row
        - no row contains two invalid (~) values (an error must not mask another)
    and writes <OutDir>\README.txt: PICT version, model SHA-256, commands, counts.

    Output files are tab-separated, UTF-8 without BOM, first line = header,
    exactly as PICT prints them (invalid values keep their ~ prefix).
    Without /r PICT is deterministic: same model + same PICT version = same cases.

    pict.exe: https://github.com/microsoft/pict/releases
    It is looked for in this order: -PictExe, tools\pict.exe, PATH.

.PARAMETER Model
    PICT model file. Default: src\test\resources\pict\quadratic.pict
.PARAMETER OutDir
    Where the generated files go. Default: src\test\resources\pict\generated
.PARAMETER Orders
    Orders to generate (numbers or "max"). Default: 2, 3, max
.PARAMETER PictExe
    Path to pict.exe if it is not in tools\ or on the PATH.

.EXAMPLE
    .\generate-pict.ps1
.EXAMPLE
    .\generate-pict.ps1 -Orders 2,3 -PictExe C:\tools\pict.exe
#>
[CmdletBinding()]
param(
    [string]   $Model   = 'src\test\resources\pict\quadratic.pict',
    [string]   $OutDir  = 'src\test\resources\pict\generated',
    [string[]] $Orders  = @('2', '3', 'max'),
    [string]   $PictExe = ''
)

$ErrorActionPreference = 'Stop'
$Root = $PSScriptRoot
if (-not $Root) { $Root = (Get-Location).Path }

function P { [IO.Path]::Combine([string[]]$args) }
function Resolve-ProjectPath([string]$p) {
    $p = $p -replace '[\\/]', [IO.Path]::DirectorySeparatorChar
    if ([IO.Path]::IsPathRooted($p)) { return $p }
    return (P $Root $p)
}
$Utf8NoBom = New-Object Text.UTF8Encoding $false

function Find-Pict {
    if ($PictExe) {
        $p = Resolve-ProjectPath $PictExe
        if (Test-Path $p) { return (Resolve-Path $p).Path }
        throw "pict not found at $p"
    }
    foreach ($c in @((P $Root 'tools' 'pict.exe'), (P $Root 'tools' 'pict'))) {
        if (Test-Path $c) { return $c }
    }
    $cmd = Get-Command pict -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Path }
    throw ("pict.exe not found. Download it from https://github.com/microsoft/pict/releases " +
           "and put it in $(P $Root 'tools'), or pass -PictExe <path>.")
}

# Runs pict and returns exit code, stdout and stderr (no PowerShell redirection:
# Windows PowerShell 5.1 would write UTF-16 files with ">").
function Invoke-Pict([string[]]$arguments) {
    $psi = New-Object Diagnostics.ProcessStartInfo
    $psi.FileName = $Pict
    $psi.Arguments = ($arguments | ForEach-Object { if ($_ -match '\s') { '"' + $_ + '"' } else { $_ } }) -join ' '
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true
    $proc = [Diagnostics.Process]::Start($psi)
    $errTask = $proc.StandardError.ReadToEndAsync()
    $out = $proc.StandardOutput.ReadToEnd()
    $proc.WaitForExit()
    [pscustomobject]@{ Exit = $proc.ExitCode; Out = $out; Err = $errTask.Result }
}

function Split-Lines([string]$text) {
    @($text -split "\r?\n" | Where-Object { $_ -ne '' })
}

# ------------------------------------------------------------------ main --

$Pict      = Find-Pict
$ModelPath = Resolve-ProjectPath $Model
$OutPath   = Resolve-ProjectPath $OutDir
if (-not (Test-Path $ModelPath)) { throw "Model not found: $ModelPath" }
New-Item -ItemType Directory -Force -Path $OutPath | Out-Null

$modelName = [IO.Path]::GetFileNameWithoutExtension($ModelPath)
$modelHash = (Get-FileHash -Algorithm SHA256 -Path $ModelPath).Hash
$version   = ''
try { $version = (Get-Item $Pict).VersionInfo.FileVersion } catch { }
if (-not $version) { $version = 'unknown (no version information in the executable)' }

# parameters declared in the model (first non-comment lines "Name: values")
$params = @()
foreach ($line in [IO.File]::ReadAllLines($ModelPath)) {
    $t = $line.Trim()
    if ($t -eq '' -or $t.StartsWith('#')) { continue }
    if ($t -match '^\{' -or $t -match '^(IF|NOT)\b' -or $t -match ';\s*$') { break }   # sub-models / constraints
    if ($t -match '^([^:]+):') { $params += $Matches[1].Trim() }
}

Write-Host ""
Write-Host "PICT    : $Pict ($version)"
Write-Host "Model   : $ModelPath"
Write-Host "Params  : $($params -join ', ')"
Write-Host "Output  : $OutPath"
Write-Host ""

$results = @()
$problems = 0
foreach ($o in $Orders) {
    $order = "$o".Trim().ToLower()
    $file  = P $OutPath ("$modelName-o$order.tsv")

    $gen = Invoke-Pict @($ModelPath, "/o:$order")
    if ($gen.Exit -ne 0) {
        throw "pict /o:$order failed (exit $($gen.Exit)):`n$($gen.Err)$($gen.Out)"
    }
    $lines = Split-Lines $gen.Out
    [IO.File]::WriteAllText($file, (($lines -join "`r`n") + "`r`n"), $Utf8NoBom)

    $st = Invoke-Pict @($ModelPath, "/o:$order", '/s')
    $stats = Split-Lines ($st.Out + "`n" + $st.Err)
    $combos = ($stats | Where-Object { $_ -match '^Combinations:\s*(\d+)' } | ForEach-Object { $Matches[1] } | Select-Object -First 1)

    # checks
    $header = $lines[0] -split "`t"
    $rows   = @($lines | Select-Object -Skip 1)
    $issues = @()
    if (($header -join ',') -ne ($params -join ',')) {
        $issues += "header '$($header -join ', ')' differs from model parameters"
    }
    $badCols = @($rows | Where-Object { ($_ -split "`t").Count -ne $header.Count }).Count
    if ($badCols -gt 0) { $issues += "$badCols row(s) with a wrong number of columns" }
    $multiInvalid = @($rows | Where-Object { @(($_ -split "`t") | Where-Object { $_.StartsWith('~') }).Count -gt 1 })
    if ($multiInvalid.Count -gt 0) { $issues += "$($multiInvalid.Count) row(s) with more than one invalid (~) value" }
    $invalidRows = @($rows | Where-Object { $_ -match '(^|\t)~' }).Count
    if ($gen.Err.Trim()) { $issues += "pict warnings: $($gen.Err.Trim())" }

    $problems += $issues.Count
    $status = 'OK'
    if ($issues.Count -gt 0) { $status = 'CHECK' }
    $color = 'Green'; if ($status -ne 'OK') { $color = 'Yellow' }
    Write-Host ("/o:{0,-4} {1,4} cases ({2} valid, {3} with one invalid value)  combinations={4}  {5}" -f `
        $order, $rows.Count, ($rows.Count - $invalidRows), $invalidRows, $combos, $status) -ForegroundColor $color
    foreach ($i in $issues) { Write-Host "         - $i" -ForegroundColor Yellow }

    $results += [pscustomobject]@{
        Order = $order; File = [IO.Path]::GetFileName($file); Cases = $rows.Count
        Valid = $rows.Count - $invalidRows; Invalid = $invalidRows; Combinations = $combos
        Command = "pict $([IO.Path]::GetFileName($ModelPath)) /o:$order"; Status = $status
    }
}

# README with everything needed to reproduce / cite the generation
$sb = New-Object Text.StringBuilder
[void]$sb.AppendLine("Generated by generate-pict.ps1 on $(Get-Date -Format 's')")
[void]$sb.AppendLine("PICT executable : $Pict")
[void]$sb.AppendLine("PICT version    : $version")
[void]$sb.AppendLine("Model           : $([IO.Path]::GetFileName($ModelPath))")
[void]$sb.AppendLine("Model SHA-256   : $modelHash")
[void]$sb.AppendLine("Parameters      : $($params -join ', ')")
[void]$sb.AppendLine("")
[void]$sb.AppendLine("Deterministic generation (no /r): same model + same PICT version = same cases.")
[void]$sb.AppendLine("Files are tab-separated, first line = header. ~value = invalid class;")
[void]$sb.AppendLine("PICT never puts two invalid values in the same case.")
[void]$sb.AppendLine("'Combinations' = number of value combinations of that order PICT had to cover (pict /s).")
[void]$sb.AppendLine("")
[void]$sb.AppendLine(("{0,-28} {1,6} {2,6} {3,8} {4,13}  {5}" -f 'File', 'Cases', 'Valid', 'Invalid', 'Combinations', 'Command'))
foreach ($r in $results) {
    [void]$sb.AppendLine(("{0,-28} {1,6} {2,6} {3,8} {4,13}  {5}" -f $r.File, $r.Cases, $r.Valid, $r.Invalid, $r.Combinations, $r.Command))
}
[IO.File]::WriteAllText((P $OutPath 'README.txt'), $sb.ToString(), $Utf8NoBom)

Write-Host ""
if ($problems -eq 0) { Write-Host "Done, all checks passed. Summary: $(P $OutPath 'README.txt')" -ForegroundColor Cyan }
else { Write-Host "Done with $problems issue(s) to check. Summary: $(P $OutPath 'README.txt')" -ForegroundColor Yellow }
