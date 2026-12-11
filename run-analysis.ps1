# Assisted AI (Claude) was used to build this code
#Requires -Version 5.1
<#
.SYNOPSIS
    Runs JaCoCo coverage and PIT mutation testing for every test class
    (whole class + each @Tag inside it), then for all suites together, and
    writes the result of this run - and only this run - in the report\ folder.

.DESCRIPTION
    The project is compiled once ("mvn clean test-compile"), then for each run
    the script calls, in ONE Maven invocation:
        mvn test org.pitest:pitest-maven:mutationCoverage  (+ filters)
    then copies target\site\jacoco and target\pit-reports into the report.

    The report folder is the record of the LAST run: its previous content is
    deleted at the start of every run (no backup, no history, no timestamp).
    It holds nothing but the JaCoCo and PIT reports and result.md, with
    relative links only, so the folder can be kept or committed as it is.

    Output layout:
        report\
          result.md                        <- every table of the run, in Markdown
                                              (made to be given to an AI / a reader):
                                              summary per target, timing, then per
                                              target the JaCoCo and PIT tables per
                                              class and the undetected mutants
          <TestClass>\
            all-tags\  jacoco\ pit\
            tag-<tag>\ jacoco\ pit\
          ALL\         jacoco\ pit\

    Maven and timing logs are working files, not part of the report: they go
    to %TEMP%\run-analysis-logs-<project>\ (also overwritten on every run).

    Test classes are found automatically under src\test\java using the
    Surefire naming rules (Test*, *Test, *Tests, *TestCase), so new suites
    are picked up without editing this script. Tags are read from the
    @Tag("...") annotations of each class.

    Times - keep them apart:
      Quality phase (ONE run, code instrumented by JaCoCo -> biased, indicative only):
        NanoTimeMs      printed by the tests (System.nanoTime in @AfterAll)
        JUnitTimeMs     Surefire/JUnit time of the test classes
        ToolingTimeSec  whole Maven + JaCoCo + PIT cycle (cost of the analysis)
      Timing phase (-TimingRuns N, no instrumentation, N repetitions) -> use these:
        NanoMedianMs    median of the System.nanoTime totals over N runs
        NanoIqrMs       interquartile range (Q3-Q1): dispersion of the measure
        NanoMsPerTest   NanoMedianMs / number of test cases
        JUnitMedianMs, JUnitMsPerTest   same, with the Surefire/JUnit time

    The summary metrics are computed on the FOCUS PACKAGE (the package of the
    test class; the whole project for ALL), so that classes a suite never
    targets do not dilute its numbers. The per-target sections of result.md
    have every class.

.PARAMETER Filter
    Only run test classes whose simple name matches this wildcard
    (e.g. "Quadratic*"). Default: all.
.PARAMETER NoClasses
    Skip the per-class "all-tags" runs.
.PARAMETER NoTags
    Skip the per-tag runs.
.PARAMETER NoAll
    Skip the final run with all suites together.
.PARAMETER SkipTags
    Tags left out everywhere: they never get their own run, and their tests are
    excluded from every Surefire/JaCoCo run and every timing run, so coverage,
    mutation and timing are all computed on the same tests (PIT already
    excludes known-bug in pom.xml). Default: known-bug.
    Pass -SkipTags @() to run every test again.
.PARAMETER ReportDir
    Folder (relative to the project) that receives the report of this run.
    Its content is REPLACED on every run. To protect other folders, a
    non-empty folder is only overwritten if it contains result.md.
    Default: report
.PARAMETER ShowMavenOutput
    Echo Maven's output to the console (it is always saved in the log folder).
.PARAMETER TimingRuns
    Number of measured timing repetitions per target (class, each tag, ALL).
    0 (default) = no timing phase. 20 is a good value.
    The timing phase runs AFTER the JaCoCo/PIT phase: no JaCoCo agent, no PIT,
    no clean, no recompilation. Every repetition is a fresh JVM.
.PARAMETER TimingRunner
    How each timing repetition is launched:
      Direct (default) - java + JUnit Platform Console Launcher, ~0.5-1 s per run.
      Maven            - "mvn surefire:test", ~5 s per run (Maven start-up).
    Both start one fresh JVM per repetition, so nanoTime values are comparable.
    JUnit time: Direct = engine total from the launcher XML, Maven = sum of the
    Surefire class times.
.PARAMETER PitTimeoutMs
    PIT timeoutConstant (ms) added to the normal test time before a mutant is
    declared TIMED_OUT (infinite loop). PIT default 4000; default here 1000,
    enough for tests that run in milliseconds.
.PARAMETER PitThreads
    PIT worker threads. Default: number of processors. Threads work on
    separate units (by default one unit per mutated class).
.PARAMETER PitUnitSize
    PIT mutationUnitSize: max mutations per unit of work. 0 (default) = PIT's
    own grouping, one unit per class. Smaller units spread one class over
    several threads, but every unit starts its own JVM (~3 s): on a 60-mutant
    class, 5 was SLOWER (43 s) than 0 (27 s). Only worth trying for classes
    with hundreds of mutants.
.PARAMETER WarmupRuns
    Repetitions run first and discarded (still logged). Default: 1.
.PARAMETER TimingOnly
    Skip the JaCoCo/PIT phase, only measure times (TimingRuns defaults to 20).

.EXAMPLE
    .\run-analysis.ps1
.EXAMPLE
    .\run-analysis.ps1 -Filter Quadratic* -NoAll
.EXAMPLE
    .\run-analysis.ps1 -TimingRuns 20
    JaCoCo/PIT for every target, then 1 warm-up + 20 measured timing runs each.
.EXAMPLE
    .\run-analysis.ps1 -TimingOnly -TimingRuns 30
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\run-analysis.ps1
#>
[CmdletBinding()]
param(
    [string]   $Filter = '*',
    [switch]   $NoClasses,
    [switch]   $NoTags,
    [switch]   $NoAll,
    [string[]] $SkipTags = @('known-bug'),
    [string]   $ReportDir = 'report',
    [switch]   $ShowMavenOutput,
    [int]      $TimingRuns = 0,
    [int]      $WarmupRuns = 1,
    [switch]   $TimingOnly,
    [ValidateSet('Direct', 'Maven')]
    [string]   $TimingRunner = 'Direct',
    [int]      $PitTimeoutMs = 1000,
    [int]      $PitThreads = [Environment]::ProcessorCount,
    [int]      $PitUnitSize = 0
)

$ErrorActionPreference = 'Stop'
$Inv = [Globalization.CultureInfo]::InvariantCulture

# ---------------------------------------------------------------- helpers --

function P { [IO.Path]::Combine([string[]]$args) }

function Fmt([double]$v, [string]$f = '0.00') { $v.ToString($f, $Inv) }

function Pct($num, $den) {
    if ($den -gt 0) { return Fmt (100.0 * $num / $den) } else { return '' }
}

function Safe-Name([string]$s) { ($s -replace '[\\/:*?"<>|\s]', '_') }

function Get-MavenCommand([string]$root) {
    foreach ($w in @('mvnw.cmd', 'mvnw')) {
        $p = P $root $w
        if (Test-Path $p) { return $p }
    }
    $cmd = Get-Command mvn -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Path }
    throw "Maven not found: install it and add it to PATH (or add the Maven wrapper to the project)."
}

function Find-TestClasses([string]$root, [string]$filter) {
    $testRoot = P $root 'src' 'test' 'java'
    if (-not (Test-Path $testRoot)) { throw "No test folder: $testRoot" }

    Get-ChildItem -Path $testRoot -Recurse -Filter '*.java' |
        Where-Object {
            $n = $_.BaseName
            ($n -like 'Test*' -or $n -like '*Test' -or $n -like '*Tests' -or $n -like '*TestCase') -and
            ($n -like $filter)
        } |
        Sort-Object FullName |
        ForEach-Object {
            $src = Get-Content -Raw -Path $_.FullName
            if ($src -match '\babstract\s+class\s+' + [regex]::Escape($_.BaseName) + '\b') { return }

            $pkg = ''
            $m = [regex]::Match($src, '(?m)^\s*package\s+([\w\.]+)\s*;')
            if ($m.Success) { $pkg = $m.Groups[1].Value }

            $tags = [regex]::Matches($src, '@Tag\s*\(\s*"([^"]+)"\s*\)') |
                    ForEach-Object { $_.Groups[1].Value } |
                    Sort-Object -Unique

            $fqcn = $_.BaseName
            if ($pkg) { $fqcn = "$pkg.$($_.BaseName)" }

            [pscustomobject]@{
                Name    = $_.BaseName
                Fqcn    = $fqcn
                Package = $pkg
                Tags    = @($tags)
            }
        }
}

# Quantiles with linear interpolation (same as Excel QUARTILE.INC / R type 7)
function Get-Stats([double[]]$values) {
    if ($null -eq $values -or $values.Count -eq 0) { return $null }
    $s = [double[]]($values | Sort-Object)
    $q = {
        param($p)
        $h  = ($s.Count - 1) * $p
        $lo = [int][math]::Floor($h); $hi = [int][math]::Ceiling($h)
        $s[$lo] + ($h - $lo) * ($s[$hi] - $s[$lo])
    }
    $mean = 0.0
    foreach ($v in $s) { $mean += $v }
    $mean /= $s.Count
    $sd = 0.0                                   # sample standard deviation (n - 1)
    if ($s.Count -gt 1) {
        foreach ($v in $s) { $sd += ($v - $mean) * ($v - $mean) }
        $sd = [math]::Sqrt($sd / ($s.Count - 1))
    }
    [pscustomobject]@{
        N      = $s.Count
        Mean   = $mean
        SD     = $sd
        Min    = $s[0]
        Q1     = (& $q 0.25)
        Median = (& $q 0.5)
        Q3     = (& $q 0.75)
        Max    = $s[$s.Count - 1]
    }
}

# Runs an external command, writes its output (stdout + stderr) to $log,
# returns the exit code and the duration.
function Invoke-Logged([string]$exe, [string[]]$cmdArgs, [string]$log) {
    "# $(Get-Date -Format s)`r`n# $exe $($cmdArgs -join ' ')`r`n" | Out-File -FilePath $log -Encoding utf8
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'          # tools write to stderr; do not treat as fatal
    try {
        if ($ShowMavenOutput) {
            & $exe @cmdArgs 2>&1 | ForEach-Object { $line = "$_"; Write-Host $line; $line } |
                Out-File -FilePath $log -Encoding utf8 -Append
        } else {
            & $exe @cmdArgs 2>&1 | ForEach-Object { "$_" } | Out-File -FilePath $log -Encoding utf8 -Append
        }
        $exit = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
    $sw.Stop()
    [pscustomobject]@{ Exit = $exit; Seconds = $sw.Elapsed.TotalSeconds }
}

function Invoke-Maven([string[]]$mvnArgs, [string]$log) { Invoke-Logged $Mvn $mvnArgs $log }

function Get-JavaCommand {
    if ($env:JAVA_HOME) {
        $p = P $env:JAVA_HOME 'bin' 'java.exe'
        if (-not (Test-Path $p)) { $p = P $env:JAVA_HOME 'bin' 'java' }
        if (Test-Path $p) { return $p }
    }
    $cmd = Get-Command java -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Path }
    throw "java not found: set JAVA_HOME or add java to PATH (or use -TimingRunner Maven)."
}

# JUnit Platform version that matches the Jupiter version of the pom (5.x.y -> 1.x.y)
function Get-JUnitPlatformVersion([string]$root) {
    $pom = Get-Content -Raw -Path (P $root 'pom.xml')
    $m = [regex]::Match($pom, '<junit\.version>\s*5\.([^<\s]+)\s*</junit\.version>')
    if (-not $m.Success) {
        $m = [regex]::Match($pom, '<artifactId>junit-jupiter[\w-]*</artifactId>\s*<version>\s*5\.([^<\s]+)\s*</version>')
    }
    if (-not $m.Success) { throw "Cannot find the JUnit Jupiter 5.x version in pom.xml (use -TimingRunner Maven)." }
    "1.$($m.Groups[1].Value)"
}

# One-time setup for -TimingRunner Direct: console launcher jar + test classpath.
# Returns @{ Java; Jar; ClassPath }.
function Initialize-DirectRunner([string]$root, [string]$logDir) {
    $tools = P $root 'target' 'timing-tools'
    New-Item -ItemType Directory -Force -Path $tools | Out-Null
    $ver = Get-JUnitPlatformVersion $root
    $jar = P $tools "junit-platform-console-standalone-$ver.jar"
    if (-not (Test-Path $jar)) {
        $r = Invoke-Maven @('-B', '-ntp', 'dependency:copy',
                            "-Dartifact=org.junit.platform:junit-platform-console-standalone:$ver",
                            "-DoutputDirectory=$tools") (P $logDir 'timing-launcher.log')
        if ($r.Exit -ne 0 -or -not (Test-Path $jar)) { throw "Could not get the JUnit console launcher, see $(P $logDir 'timing-launcher.log')" }
    }
    $cpFile = P $tools 'cp.txt'
    $r = Invoke-Maven @('-B', '-ntp', 'dependency:build-classpath', "-Dmdep.outputFile=$cpFile",
                        '-Dmdep.includeScope=test',
                        '-DexcludeGroupIds=org.junit.jupiter,org.junit.platform,org.opentest4j,org.apiguardian') (P $logDir 'timing-classpath.log')
    if ($r.Exit -ne 0 -or -not (Test-Path $cpFile)) { throw "Could not build the test classpath, see $(P $logDir 'timing-classpath.log')" }
    $deps = (Get-Content -Raw -Path $cpFile)
    if ($deps) { $deps = $deps.Trim() }
    $cp = @((P $root 'target' 'classes'), (P $root 'target' 'test-classes'))
    if ($deps) { $cp += $deps }
    [pscustomobject]@{ Java = (Get-JavaCommand); Jar = $jar; ClassPath = ($cp -join [IO.Path]::PathSeparator) }
}

# One timing repetition without Maven: fresh JVM running the JUnit console launcher.
# Same selection as "mvn surefire:test -Dtest=<fqcn> -Dgroups=<tag>" (no tag exclusion).
function Invoke-JUnitDirect([string]$TestFqcn, [string]$Tag, [string]$log, [string]$xmlDir) {
    $a = @('-jar', $Direct.Jar, 'execute', '--disable-banner', '--details=none',
           '--class-path', $Direct.ClassPath, '--reports-dir', $xmlDir)
    if ($TestFqcn) { $a += @('--select-class', $TestFqcn) }
    else {
        # ALL: Surefire's default includes (Test*, *Test, *Tests, *TestCase)
        $a += @('--scan-class-path', (P $ProjectRoot 'target' 'test-classes'),
                '--include-classname', '^(.*\.)?(Test\w*|\w*Test|\w*Tests|\w*TestCase)$')
    }
    if ($Tag) { $a += @('--include-tag', $Tag) }
    foreach ($t in $SkipTags) { if ($t) { $a += @('--exclude-tag', $t) } }
    Invoke-Logged $Direct.Java $a $log
}

# Surefire / JUnit 5 filters shared by both phases
function Get-TestFilterArgs([string]$TestFqcn, [string]$Tag) {
    $a = @()
    if ($TestFqcn) { $a += "-Dtest=$TestFqcn"; $a += '-Dsurefire.failIfNoSpecifiedTests=false' }
    if ($Tag)      { $a += "-Dgroups=$Tag" }
    $skip = @($SkipTags | Where-Object { $_ })
    if ($skip.Count -gt 0) { $a += "-DexcludedGroups=$($skip -join ',')" }   # Surefire (PIT: pom.xml)
    $a
}

# ------------------------------------------------------- report readers --

function Read-Jacoco([string]$csvPath) {
    if (-not (Test-Path $csvPath)) { return @() }
    @(Import-Csv -Path $csvPath | ForEach-Object {
        [pscustomobject]@{
            Package   = $_.PACKAGE
            Class     = $_.CLASS                      # inner classes: Outer.Inner
            InstrMiss = [int]$_.INSTRUCTION_MISSED;  InstrCov = [int]$_.INSTRUCTION_COVERED
            BrMiss    = [int]$_.BRANCH_MISSED;       BrCov    = [int]$_.BRANCH_COVERED
            LineMiss  = [int]$_.LINE_MISSED;         LineCov  = [int]$_.LINE_COVERED
            MethMiss  = [int]$_.METHOD_MISSED;       MethCov  = [int]$_.METHOD_COVERED
        }
    })
}

function Read-Pit([string]$xmlPath) {
    if (-not (Test-Path $xmlPath)) { return @() }
    $doc = New-Object Xml.XmlDocument
    $doc.Load($xmlPath)
    @($doc.SelectNodes('//mutation') | ForEach-Object {
        $cls = $_.SelectSingleNode('mutatedClass').InnerText -replace '\$', '.'
        # package = everything before the first segment that starts with an upper-case letter
        $parts = $cls.Split('.')
        $pk = @(); $cn = @(); $inClass = $false
        foreach ($s in $parts) {
            if (-not $inClass -and $s.Length -gt 0 -and [char]::IsUpper($s[0])) { $inClass = $true }
            if ($inClass) { $cn += $s } else { $pk += $s }
        }
        $node = $_
        $txt = { param($n) $x = $node.SelectSingleNode($n); if ($x) { $x.InnerText } else { '' } }
        $line = 0
        [void][int]::TryParse((& $txt 'lineNumber'), [ref]$line)
        [pscustomobject]@{
            Package     = ($pk -join '.')
            Class       = ($cn -join '.')
            Status      = $_.GetAttribute('status')
            Detected    = ($_.GetAttribute('detected') -eq 'true')
            Method      = (& $txt 'mutatedMethod')
            Line        = $line
            Mutator     = ((& $txt 'mutator') -replace '^.*\.', '')     # short name of the mutator class
            Description = (& $txt 'description')
        }
    })
}

function Read-Surefire([string]$dir) {
    $r = [pscustomobject]@{ Tests = 0; Failures = 0; Errors = 0; Skipped = 0; TimeSec = 0.0 }
    if (-not (Test-Path $dir)) { return $r }
    Get-ChildItem -Path $dir -Filter 'TEST-*.xml' | ForEach-Object {
        $doc = New-Object Xml.XmlDocument
        $doc.Load($_.FullName)
        $ts = $doc.SelectSingleNode('/testsuite')
        if ($ts) {
            $r.Tests    += [int]$ts.GetAttribute('tests')
            $r.Failures += [int]$ts.GetAttribute('failures')
            $r.Errors   += [int]$ts.GetAttribute('errors')
            $r.Skipped  += [int]$ts.GetAttribute('skipped')
            $t = $ts.GetAttribute('time') -replace ',', '.'
            if ($t) { $r.TimeSec += [double]::Parse($t, $Inv) }
        }
    }
    $r
}

# Pure test execution time printed by the test classes themselves
# (@AfterAll -> "Total execution time: X ms", measured with System.nanoTime()).
# Only the Surefire section of mvn.log is read: PIT re-runs the tests and its
# minions print the same line again ("MINION : Total execution time ..."),
# which is tooling, not the test run. Several classes (ALL run) are summed.
# -AllLines: log of a direct JUnit launcher run (no Maven sections) -> every line counts.
function Read-NanoTime([string]$log, [switch]$AllLines) {
    if (-not (Test-Path $log)) { return '' }
    $inSurefire = [bool]$AllLines; $sum = 0.0; $found = $false
    foreach ($line in [IO.File]::ReadLines($log)) {
        if (-not $AllLines -and $line -match '^\[INFO\] --- ') { $inSurefire = ($line -match '--- (maven-)?surefire[:-]'); continue }
        if ($inSurefire -and $line -match '^\s*Total execution time:\s*([0-9]+(?:[.,][0-9]+)?)\s*ms') {
            $sum += [double]::Parse(($Matches[1] -replace ',', '.'), $Inv); $found = $true
        }
    }
    if ($found) { return (Fmt $sum '0.000') } else { return '' }
}

function Measure-Jacoco($rows) {
    $s = @{ IM = 0; IC = 0; BM = 0; BC = 0; LM = 0; LC = 0; MM = 0; MC = 0 }
    foreach ($r in $rows) {
        $s.IM += $r.InstrMiss; $s.IC += $r.InstrCov
        $s.BM += $r.BrMiss;    $s.BC += $r.BrCov
        $s.LM += $r.LineMiss;  $s.LC += $r.LineCov
        $s.MM += $r.MethMiss;  $s.MC += $r.MethCov
    }
    [ordered]@{
        'Line%'        = Pct $s.LC ($s.LC + $s.LM)
        'Branch%'      = Pct $s.BC ($s.BC + $s.BM)
        'Instruction%' = Pct $s.IC ($s.IC + $s.IM)
        'Method%'      = Pct $s.MC ($s.MC + $s.MM)
        # covered/total, for the per-class tables of result.md
        'Lines'        = "$($s.LC)/$($s.LC + $s.LM)"
        'Branches'     = "$($s.BC)/$($s.BC + $s.BM)"
        'Instructions' = "$($s.IC)/$($s.IC + $s.IM)"
        'Methods'      = "$($s.MC)/$($s.MC + $s.MM)"
    }
}

function Measure-Pit($muts) {
    $total = 0; $detected = 0; $killed = 0; $survived = 0; $noCov = 0; $timedOut = 0
    foreach ($m in $muts) {                      # one pass (fast with thousands of mutations)
        $total++
        if ($m.Detected) { $detected++ }
        switch ($m.Status) {
            'KILLED'      { $killed++ }
            'SURVIVED'    { $survived++ }
            'NO_COVERAGE' { $noCov++ }
            'TIMED_OUT'   { $timedOut++ }
        }
    }
    [ordered]@{
        'Mutations'      = $total
        'Killed'         = $killed
        'Survived'       = $survived
        'NoCoverage'     = $noCov
        'TimedOut'       = $timedOut
        'OtherDetected'  = $detected - $killed - $timedOut
        'MutationScore%' = Pct $detected $total
        'TestStrength%'  = Pct $detected ($total - $noCov)
    }
}

# ------------------------------------------------------------- one run --

function Invoke-AnalysisRun {
    param(
        [string]$Scope,          # Class | Tag | All
        [string]$Suite,
        [string]$Tag,
        [string]$TestFqcn,
        [string]$FocusPackage,   # '' = whole project
        [string]$OutDir,         # report folder of this target (jacoco\, pit\)
        [string]$LogDir          # working folder of this target (mvn.log)
    )

    New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
    New-Item -ItemType Directory -Force -Path $LogDir | Out-Null

    # No "mvn clean" per run (the project is compiled once before phase 1):
    # only the outputs of the previous run are removed.
    $target = P $ProjectRoot 'target'
    foreach ($old in @((P $target 'jacoco.exec'), (P $target 'site' 'jacoco'),
                       (P $target 'pit-reports'), (P $target 'surefire-reports'))) {
        if (Test-Path $old) { Remove-Item -Path $old -Recurse -Force }
    }

    $mvnArgs = @(
        '-B', '-ntp', 'test', 'org.pitest:pitest-maven:mutationCoverage',
        '-Dmaven.test.failure.ignore=true',      # keep going if a test fails -> JaCoCo report still built
        '-DoutputFormats=HTML,XML,CSV',          # PIT: XML/CSV for analysis
        '-DfailWhenNoMutations=false',
        '-DtimestampedReports=false',
        "-DtimeoutConstant=$PitTimeoutMs",       # PIT: shorter wait for infinite-loop mutants
        "-Dthreads=$PitThreads",                 # PIT: parallel minions
        "-DmutationUnitSize=$PitUnitSize"        # PIT: 0 = one unit (one minion JVM) per class
    )
    $mvnArgs += Get-TestFilterArgs $TestFqcn $Tag
    if ($TestFqcn) { $mvnArgs += "-DtargetTests=$TestFqcn" }   # PIT test filter
    if ($Tag)      { $mvnArgs += "-DincludedGroups=$Tag" }     # PIT tag filter

    $log = P $LogDir 'mvn.log'
    $mv  = Invoke-Maven $mvnArgs $log
    $exit = $mv.Exit

    # copy the JaCoCo and PIT reports into the report folder (nothing else goes there)
    $copies = @(
        @{ From = (P $target 'site' 'jacoco'); To = (P $OutDir 'jacoco') },
        @{ From = (P $target 'pit-reports');   To = (P $OutDir 'pit') }
    )
    foreach ($c in $copies) {
        if (Test-Path $c.From) { Copy-Item -Path $c.From -Destination $c.To -Recurse -Force }
    }

    # read results
    $jac  = Read-Jacoco (P $OutDir 'jacoco' 'jacoco.csv')
    $pit  = Read-Pit    (P $OutDir 'pit' 'mutations.xml')
    $sf   = Read-Surefire (P $target 'surefire-reports')

    $jacFocus = $jac; $pitFocus = $pit
    if ($FocusPackage) {
        $jacFocus = @($jac | Where-Object { $_.Package -eq $FocusPackage })
        $pitFocus = @($pit | Where-Object { $_.Package -eq $FocusPackage })
    }

    $hasJac = Test-Path (P $OutDir 'jacoco' 'jacoco.csv')
    $hasPit = Test-Path (P $OutDir 'pit' 'mutations.xml')
    $status = 'OK'
    if (-not $hasJac -and -not $hasPit) { $status = 'MAVEN_FAILED' }
    elseif (-not $hasPit)               { $status = 'PIT_FAILED' }
    elseif (-not $hasJac)               { $status = 'JACOCO_MISSING' }
    elseif ($sf.Tests -eq 0)            { $status = 'NO_TESTS' }
    elseif ($sf.Failures + $sf.Errors -gt 0) { $status = 'TEST_FAILURES' }
    elseif ($exit -ne 0)                { $status = 'MAVEN_ERROR' }

    $row = [ordered]@{
        'RunTimestamp' = $RunStamp
        'Scope'        = $Scope
        'Suite'        = $Suite
        'Tag'          = $Tag
        'FocusPackage' = $(if ($FocusPackage) { $FocusPackage } else { '(all)' })
        'Status'       = $status
        'Tests'        = $sf.Tests
        'Failures'     = $sf.Failures
        'Errors'       = $sf.Errors
        'Skipped'      = $sf.Skipped
    }
    (Measure-Jacoco $jacFocus).GetEnumerator() | ForEach-Object { $row[$_.Key] = $_.Value }
    (Measure-Pit    $pitFocus).GetEnumerator() | ForEach-Object { $row[$_.Key] = $_.Value }
    # three different times - do not mix them up:
    $row['NanoTimeMs']     = Read-NanoTime $log                # pure test code, System.nanoTime() in the tests
    $row['JUnitTimeMs']    = Fmt ($sf.TimeSec * 1000) '0.000'       # JUnit/Surefire time for the test classes
    $row['ToolingTimeSec'] = Fmt $mv.Seconds                  # whole Maven + JaCoCo + PIT cycle
    $row['ReportDir']   = $OutDir.Substring($RunDir.Length).TrimStart('\', '/')
    $summary = [pscustomobject]$row

    # details: one row per production class (JaCoCo and PIT joined)
    # rows grouped once by "Package|Class" (no Where-Object per class)
    $jacBy = @{}; $pitBy = @{}
    foreach ($r in $jac) {
        $k = "$($r.Package)|$($r.Class)"
        if (-not $jacBy.ContainsKey($k)) { $jacBy[$k] = New-Object System.Collections.Generic.List[object] }
        $jacBy[$k].Add($r)
    }
    foreach ($r in $pit) {
        $k = "$($r.Package)|$($r.Class)"
        if (-not $pitBy.ContainsKey($k)) { $pitBy[$k] = New-Object System.Collections.Generic.List[object] }
        $pitBy[$k].Add($r)
    }
    $keys = @($jacBy.Keys) + @($pitBy.Keys) | Sort-Object -Unique
    $details = foreach ($k in $keys) {
        $pk, $cn = $k.Split('|')
        $d = [ordered]@{
            'RunTimestamp' = $RunStamp; 'Scope' = $Scope; 'Suite' = $Suite; 'Tag' = $Tag
            'Package' = $pk; 'Class' = $cn
        }
        foreach ($kv in (Measure-Jacoco $jacBy[$k]).GetEnumerator()) { $d[$kv.Key] = $kv.Value }
        foreach ($kv in (Measure-Pit    $pitBy[$k]).GetEnumerator()) { $d[$kv.Key] = $kv.Value }
        [pscustomobject]$d
    }

    $color = 'Green'
    if ($status -ne 'OK') { $color = 'Yellow' }
    if ($status -like '*FAILED') { $color = 'Red' }
    $nano = $summary.NanoTimeMs
    if (-not $nano) { $nano = '-' }
    Write-Host ("{0,-14} tests={1,-4} line={2,6}% branch={3,6}% mutation={4,6}% strength={5,6}% | tooling {6}s" -f `
        $status, $sf.Tests, $summary.'Line%', $summary.'Branch%', $summary.'MutationScore%',
        $summary.'TestStrength%', [int]$mv.Seconds) -ForegroundColor $color

    # mutants no test detected (SURVIVED, NO_COVERAGE): what result.md lists one by one
    # (focus package only: the classes this suite does not target are all NO_COVERAGE, pure noise)
    $undetected = @($pitFocus | Where-Object { -not $_.Detected } | Sort-Object Package, Class, Line, Mutator)

    [pscustomobject]@{ Summary = $summary; Details = @($details); Undetected = $undetected }
}

# ---------------------------------------------------------- timing phase --

# Runs "mvn surefire:test" Warmup+N times for one target, without JaCoCo/PIT,
# and returns the statistics + the raw rows.
function Invoke-TimingRuns {
    param([string]$Scope, [string]$Suite, [string]$Tag, [string]$TestFqcn, [string]$LogDir)

    $dir = P $LogDir 'timing'
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $sfDir = P $ProjectRoot 'target' 'surefire-reports'

    $mvnArgs = @('-B', '-ntp', 'surefire:test', '-Djacoco.skip=true', '-Dmaven.test.failure.ignore=true')
    $mvnArgs += Get-TestFilterArgs $TestFqcn $Tag

    $raw = New-Object System.Collections.Generic.List[object]
    $total = $WarmupRuns + $TimingRuns
    for ($k = 1; $k -le $total; $k++) {
        $warm = ($k -le $WarmupRuns)
        if ($warm) { $name = 'warmup-{0:D2}' -f $k } else { $name = 'run-{0:D2}' -f ($k - $WarmupRuns) }
        $log = P $dir "$name.log"

        if ($TimingRunner -eq 'Direct') {
            $xmlDir = P $ProjectRoot 'target' 'timing-xml'
            if (Test-Path $xmlDir) { Remove-Item -Path $xmlDir -Recurse -Force }   # only this run's XML
            $mv   = Invoke-JUnitDirect $TestFqcn $Tag $log $xmlDir
            $sf   = Read-Surefire $xmlDir
            $nano = Read-NanoTime $log -AllLines
        } else {
            if (Test-Path $sfDir) { Remove-Item -Path $sfDir -Recurse -Force }     # only this run's XML
            $mv   = Invoke-Maven $mvnArgs $log
            $sf   = Read-Surefire $sfDir
            $nano = Read-NanoTime $log
        }

        $iter = 0
        if (-not $warm) { $iter = $k - $WarmupRuns }
        $raw.Add([pscustomobject][ordered]@{
            'RunTimestamp' = $RunStamp; 'Scope' = $Scope; 'Suite' = $Suite; 'Tag' = $Tag
            'Runner'       = $TimingRunner
            'Iteration'    = $iter
            'Warmup'       = $warm
            'Tests'        = $sf.Tests
            'Failures'     = $sf.Failures + $sf.Errors
            'NanoTimeMs'   = $nano
            'JUnitTimeMs'  = Fmt ($sf.TimeSec * 1000) '0.000'
            'ProcessSec'   = Fmt $mv.Seconds             # whole process (JVM start-up included)
            'ExitCode'     = $mv.Exit
        })
        if ($warm) { Write-Host 'w' -NoNewline -ForegroundColor DarkGray }
        elseif ($sf.Failures + $sf.Errors -gt 0 -or $sf.Tests -eq 0) { Write-Host 'x' -NoNewline -ForegroundColor Yellow }
        else { Write-Host '.' -NoNewline }
    }

    $measured = @($raw | Where-Object { -not $_.Warmup })
    $nanoVals  = [double[]]@($measured | Where-Object { $_.NanoTimeMs -ne '' } |
                             ForEach-Object { [double]::Parse($_.NanoTimeMs, $Inv) })
    $junitVals = [double[]]@($measured | ForEach-Object { [double]::Parse($_.JUnitTimeMs, $Inv) })
    $ns = Get-Stats $nanoVals
    $js = Get-Stats $junitVals

    $tests = 0
    if ($measured.Count -gt 0) { $tests = [int]($measured | Measure-Object -Property Tests -Maximum).Maximum }
    $status = 'OK'
    if ($tests -eq 0) { $status = 'NO_TESTS' }
    elseif (@($measured | Where-Object { $_.Failures -gt 0 -or $_.Tests -ne $tests }).Count -gt 0) { $status = 'UNSTABLE' }

    $f = { param($v) if ($null -eq $v) { '' } else { Fmt $v '0.000' } }
    $perTest = { param($st) if ($null -eq $st -or $tests -eq 0) { '' } else { Fmt ($st.Median / $tests) '0.000' } }
    $stats = [ordered]@{
        'TimingStatus'   = $status
        'TimingRuns'     = $measured.Count
        'TimingTests'    = $tests
        'NanoMeanMs'     = $(if ($ns) { & $f $ns.Mean } else { '' })
        'NanoSdMs'       = $(if ($ns) { & $f $ns.SD } else { '' })
        'JUnitMeanMs'    = $(if ($js) { & $f $js.Mean } else { '' })
        'JUnitSdMs'      = $(if ($js) { & $f $js.SD } else { '' })
        'NanoMedianMs'   = $(if ($ns) { & $f $ns.Median } else { '' })
        'NanoQ1Ms'       = $(if ($ns) { & $f $ns.Q1 } else { '' })
        'NanoQ3Ms'       = $(if ($ns) { & $f $ns.Q3 } else { '' })
        'NanoIqrMs'      = $(if ($ns) { & $f ($ns.Q3 - $ns.Q1) } else { '' })
        'NanoMinMs'      = $(if ($ns) { & $f $ns.Min } else { '' })
        'NanoMaxMs'      = $(if ($ns) { & $f $ns.Max } else { '' })
        'NanoMsPerTest'  = (& $perTest $ns)
        'JUnitMedianMs'  = $(if ($js) { & $f $js.Median } else { '' })
        'JUnitIqrMs'     = $(if ($js) { & $f ($js.Q3 - $js.Q1) } else { '' })
        'JUnitMsPerTest' = (& $perTest $js)
    }

    $color = 'Green'
    if ($status -ne 'OK') { $color = 'Yellow' }
    $nm = $stats.NanoMedianMs; if (-not $nm) { $nm = '-' }
    $ni = $stats.NanoIqrMs;    if (-not $ni) { $ni = '-' }
    $np = $stats.NanoMsPerTest; if (-not $np) { $np = '-' }
    Write-Host (" {0,-9} tests={1,-4} nanoTime median {2} ms (IQR {3}) = {4} ms/test | junit median {5} ms" -f `
        $status, $tests, $nm, $ni, $np, $stats.JUnitMedianMs) -ForegroundColor $color

    [pscustomobject]@{ Stats = $stats; Raw = $raw }
}

# ------------------------------------------------------------ result.md --

function MdCell($v) {
    (([string]$v) -replace '\r?\n', ' ' -replace '\|', '\|' -replace '<', '\<').Trim()
}

# property value or '' when the object does not have it
function V($o, [string]$n) {
    if ($null -ne $o -and $o.PSObject.Properties[$n] -and $null -ne $o.$n) { return $o.$n }
    return ''
}

# "covered/total (pct%)" for one JaCoCo counter of a details row
function MdCov($d, [string]$counts, [string]$pct) {
    $p = V $d $pct
    if ("$p" -eq '') { return 'n/a' }
    "$(V $d $counts) ($p%)"
}

function MdTable([string[]]$headers, $rows) {
    '| ' + ($headers -join ' | ') + ' |'
    '|' + (@($headers | ForEach-Object { ' --- ' }) -join '|') + '|'
    foreach ($r in $rows) { '| ' + (@($r | ForEach-Object { MdCell $_ }) -join ' | ') + ' |' }
}

# Writes <report>\result.md from the plan (every finished target carries its
# Summary / Details / Undetected). Called after every target, so the file is
# always coherent with the report folders next to it.
function Write-ResultMd([string]$state) {
    $done = @($plan | Where-Object { $_.Summary }).Count
    $lines = & {
        '# Test analysis result'
        ''
        'Generated by `run-analysis.ps1`. The folder that contains this file is overwritten on every run:'
        'it always describes the LAST run only (JaCoCo and PIT HTML/XML/CSV reports are in the sub-folders).'
        ''
        '## Run'
        ''
        "- Started: $RunStarted"
        "- Status: $state ($done of $($plan.Count) targets finished)"
        "- Java: $($Versions.Java)"
        "- JUnit Jupiter $($Versions.JUnit), JaCoCo $($Versions.Jacoco), PIT $($Versions.Pit)"
        "- Filter: ``$Filter``; skipped tags: $(if (@($SkipTags | Where-Object { $_ }).Count) { ($SkipTags -join ', ') } else { '(none)' })"
        "- Targets: per class = $(-not $NoClasses), per tag = $(-not $NoTags), all suites together = $(-not $NoAll)"
        if ($TimingOnly) { '- Coverage + mutation phase: skipped (-TimingOnly)' }
        else { "- Coverage + mutation phase: 1 run per target; PIT threads=$PitThreads, mutationUnitSize=$PitUnitSize, timeoutConstant=$PitTimeoutMs ms" }
        if ($TimingRuns -gt 0) { "- Timing phase: $WarmupRuns warm-up (discarded) + $TimingRuns measured runs per target, runner $TimingRunner, no JaCoCo/PIT" }
        else { '- Timing phase: not run' }
        ''
        '## How to read this file'
        ''
        '- A *target* is one test class (all its tags), one `@Tag` of one test class, or `ALL` (every suite together).'
        '- Summary metrics are computed on the *focus package* (the package of the test class; the whole project for `ALL`), so production classes a suite never targets do not dilute its numbers. The per-target sections list every production class.'
        '- Mutation % = detected mutants / all mutants. Strength % = detected mutants / covered mutants (NoCoverage excluded).'
        '- Tests excluded by the skipped tags are excluded everywhere (coverage, mutation, timing).'
        '- Tooling (s) is the cost of the whole Maven + JaCoCo + PIT cycle, NOT a test execution time. Test execution times are only in the Timing section (median over N un-instrumented runs, System.nanoTime measured by the tests).'
        ''

        if (-not $TimingOnly) {
            '## Summary: coverage and mutation per target'
            ''
            $rows = New-Object System.Collections.Generic.List[object]
            foreach ($p in $plan) {
                $s = $p.Summary
                if (-not $s) { continue }
                $rows.Add(@($s.Scope, $s.Suite, $s.Tag, $s.Status, $s.Tests, ([int]$s.Failures + [int]$s.Errors),
                            (V $s 'Line%'), (V $s 'Branch%'), (V $s 'Instruction%'), (V $s 'Method%'),
                            (V $s 'Mutations'), (V $s 'Killed'), (V $s 'Survived'), (V $s 'NoCoverage'), (V $s 'TimedOut'),
                            (V $s 'MutationScore%'), (V $s 'TestStrength%'), (V $s 'ToolingTimeSec')))
            }
            if ($rows.Count -gt 0) {
                MdTable @('Scope', 'Suite', 'Tag', 'Status', 'Tests', 'Failed', 'Line %', 'Branch %', 'Instruction %', 'Method %',
                          'Mutations', 'Killed', 'Survived', 'NoCoverage', 'TimedOut', 'Mutation %', 'Strength %', 'Tooling (s)') $rows
            } else { '_No target finished yet._' }
            ''
        }

        $timed = @($plan | Where-Object { $_.Summary -and (V $_.Summary 'TimingStatus') -ne '' })
        if ($timed.Count -gt 0) {
            '## Timing: test execution time per target'
            ''
            'All times in milliseconds. Mean and SD (sample standard deviation) and median and IQR are computed over the measured runs. nanoTime =sum of the `Total execution time` values printed by the test classes (System.nanoTime, @AfterAll). JUnit = time reported by JUnit (includes engine overhead).'
            ''
            $rows = New-Object System.Collections.Generic.List[object]
            foreach ($p in $timed) {
                $s = $p.Summary
                $rows.Add(@($s.Scope, $s.Suite, $s.Tag, $s.TimingStatus, $s.TimingTests, $s.TimingRuns,
                            $s.NanoMeanMs, $s.NanoSdMs, $s.NanoMedianMs, $s.NanoQ1Ms, $s.NanoQ3Ms, $s.NanoIqrMs, $s.NanoMinMs, $s.NanoMaxMs, $s.NanoMsPerTest,
                            $s.JUnitMeanMs, $s.JUnitSdMs, $s.JUnitMedianMs, $s.JUnitIqrMs, $s.JUnitMsPerTest))
            }
            MdTable @('Scope', 'Suite', 'Tag', 'Status', 'Tests', 'Runs', 'nanoTime mean', 'nanoTime SD', 'nanoTime median', 'Q1', 'Q3', 'IQR', 'Min', 'Max', 'nanoTime ms/test',
                      'JUnit mean', 'JUnit SD', 'JUnit median', 'JUnit IQR', 'JUnit ms/test') $rows
            ''
        }

        if (-not $TimingOnly) {
            '## Details per target (from the JaCoCo and PIT reports)'
            ''
            foreach ($p in $plan) {
                $s = $p.Summary
                if (-not $s) { continue }
                $rel = ($p.Rel -replace '\\', '/')
                "### $($p.Label)"
                ''
                "- Status: $($s.Status); tests run: $($s.Tests); failures + errors: $([int]$s.Failures + [int]$s.Errors); skipped: $($s.Skipped); focus package: $($s.FocusPackage)"
                $links = @()
                if (Test-Path (P $p.Out 'jacoco' 'index.html')) { $links += "[JaCoCo]($rel/jacoco/index.html)" }
                if (Test-Path (P $p.Out 'pit' 'index.html'))    { $links += "[PIT]($rel/pit/index.html)" }
                if ($links.Count -gt 0) { "- Full reports: $($links -join ', ')" }
                ''

                '**JaCoCo coverage per production class** (covered/total)'
                ''
                $rows = New-Object System.Collections.Generic.List[object]
                foreach ($d in $p.Details) {
                    if ((V $d 'Lines') -eq '') { continue }
                    $rows.Add(@($d.Package, $d.Class, (MdCov $d 'Lines' 'Line%'), (MdCov $d 'Branches' 'Branch%'),
                                (MdCov $d 'Instructions' 'Instruction%'), (MdCov $d 'Methods' 'Method%')))
                }
                if ($rows.Count -gt 0) { MdTable @('Package', 'Class', 'Lines', 'Branches', 'Instructions', 'Methods') $rows }
                else { '_No JaCoCo report for this target._' }
                ''

                '**PIT mutation testing per production class**'
                ''
                $rows = New-Object System.Collections.Generic.List[object]
                foreach ($d in $p.Details) {
                    if ([int](V $d 'Mutations') -eq 0) { continue }
                    $rows.Add(@($d.Package, $d.Class, $d.Mutations, $d.Killed, $d.Survived, $d.NoCoverage, $d.TimedOut,
                                $d.'MutationScore%', $d.'TestStrength%'))
                }
                if ($rows.Count -gt 0) { MdTable @('Package', 'Class', 'Mutations', 'Killed', 'Survived', 'NoCoverage', 'TimedOut', 'Mutation %', 'Strength %') $rows }
                else { '_No PIT mutations for this target._' }
                ''

                $und = @($p.Undetected)
                "**Undetected mutants in the focus package ($($s.FocusPackage)): $($und.Count)** (SURVIVED = covered by a test but not killed; NO_COVERAGE = no test executes the line)"
                ''
                if ($und.Count -gt 0) {
                    $rows = New-Object System.Collections.Generic.List[object]
                    foreach ($m in $und) {
                        $rows.Add(@("$($m.Package).$($m.Class)".TrimStart('.'), $m.Method, $m.Line, $m.Status, $m.Mutator, $m.Description))
                    }
                    MdTable @('Class', 'Method', 'Line', 'Status', 'Mutator', 'Description') $rows
                    ''
                }
            }
        }
    }
    [IO.File]::WriteAllText((P $RunDir 'result.md'), (($lines -join "`n") + "`n"), (New-Object Text.UTF8Encoding $false))
}

function Get-JavaVersion {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $l = & (Get-JavaCommand) -version 2>&1 | ForEach-Object { "$_" } | Select-Object -First 1
        if ($l) { return "$l" }
        return 'unknown'
    } catch { return 'unknown' }
    finally { $ErrorActionPreference = $prev }
}

function Get-PomProperty([string]$pom, [string]$name) {
    $m = [regex]::Match($pom, '<' + [regex]::Escape($name) + '>\s*([^<\s]+)\s*</' + [regex]::Escape($name) + '>')
    if ($m.Success) { return $m.Groups[1].Value }
    return '?'
}

# ---------------------------------------------------------------- main --

$ProjectRoot = $PSScriptRoot
if (-not $ProjectRoot) { $ProjectRoot = (Get-Location).Path }
if (-not (Test-Path (P $ProjectRoot 'pom.xml'))) { throw "pom.xml not found next to the script ($ProjectRoot)." }

if ($TimingOnly -and $TimingRuns -le 0) { $TimingRuns = 20 }
if ($TimingRuns -lt 0 -or $WarmupRuns -lt 0) { throw "-TimingRuns and -WarmupRuns must be >= 0." }

$ReportReady = $false
Push-Location $ProjectRoot
try {
    $Mvn        = Get-MavenCommand $ProjectRoot
    $RunStamp   = Get-Date -Format 'yyyy-MM-dd_HHmmss'
    $RunStarted = Get-Date -Format 'yyyy-MM-dd HH:mm:ss'
    $RunDir     = [IO.Path]::GetFullPath((P $ProjectRoot $ReportDir))
    # logs are working files, not part of the report; outside target\ ("mvn clean" deletes it)
    $WorkDir    = P ([IO.Path]::GetTempPath()) ('run-analysis-logs-' + (Safe-Name (Split-Path -Leaf $ProjectRoot)))
    $target     = P $ProjectRoot 'target'

    $pomText  = Get-Content -Raw -Path (P $ProjectRoot 'pom.xml')
    $Versions = @{
        Java   = (Get-JavaVersion)
        JUnit  = (Get-PomProperty $pomText 'junit.version')
        Jacoco = (Get-PomProperty $pomText 'jacoco.version')
        Pit    = (Get-PomProperty $pomText 'pitest.version')
    }

    $classes = @(Find-TestClasses $ProjectRoot $Filter)
    if ($classes.Count -eq 0) { throw "No test classes match '$Filter' under src\test\java." }

    # build the plan
    $plan = New-Object System.Collections.Generic.List[object]
    $addTarget = {
        param($scope, $suite, $tag, $fqcn, $pkg, $rel, $label)
        $plan.Add(@{ Scope = $scope; Suite = $suite; Tag = $tag; Fqcn = $fqcn; Pkg = $pkg; Rel = $rel; Label = $label
                     Out = (P $RunDir $rel); Log = (P $WorkDir $rel)
                     Summary = $null; Details = @(); Undetected = @() })
    }
    foreach ($c in $classes) {
        $suiteDir = Safe-Name $c.Name
        if (-not $NoClasses) {
            & $addTarget 'Class' $c.Name '' $c.Fqcn $c.Package (P $suiteDir 'all-tags') "$($c.Name) [all tags]"
        }
        if (-not $NoTags) {
            foreach ($t in $c.Tags) {
                if ($SkipTags -contains $t) { continue }
                & $addTarget 'Tag' $c.Name $t $c.Fqcn $c.Package (P $suiteDir ('tag-' + (Safe-Name $t))) "$($c.Name) [tag=$t]"
            }
        }
    }
    if (-not $NoAll) { & $addTarget 'All' 'ALL' '' '' '' 'ALL' 'ALL' }
    if ($plan.Count -eq 0) { throw "Nothing to run (-NoClasses, -NoTags and -NoAll leave no target)." }

    # The report folder always holds the LAST run only: its previous content is
    # deleted, never backed up. Safety: only a folder this script wrote
    # (it contains result.md) or an empty one is wiped.
    if (Test-Path -LiteralPath $RunDir) {
        $old = @(Get-ChildItem -LiteralPath $RunDir -Force)
        if ($old.Count -gt 0) {
            if (-not (Test-Path -LiteralPath (P $RunDir 'result.md'))) {
                throw "Refusing to overwrite '$RunDir': it is not empty and has no result.md, so it was not written by this script. Empty it or choose another -ReportDir."
            }
            $old | Remove-Item -Recurse -Force
        }
    }
    New-Item -ItemType Directory -Force -Path $RunDir | Out-Null
    if (Test-Path -LiteralPath $WorkDir) { Remove-Item -LiteralPath $WorkDir -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $WorkDir | Out-Null
    Write-ResultMd 'IN PROGRESS'
    $ReportReady = $true

    Write-Host ""
    Write-Host "Project : $ProjectRoot"
    Write-Host "Maven   : $Mvn"
    Write-Host "Suites  : $(($classes | ForEach-Object { $_.Name }) -join ', ')"
    Write-Host "Targets : $($plan.Count)"
    if ($TimingOnly) { Write-Host "Phase 1 : skipped (-TimingOnly)" }
    else             { Write-Host "Phase 1 : JaCoCo + PIT, 1 run per target" }
    if ($TimingRuns -gt 0) { Write-Host "Phase 2 : timing, $WarmupRuns warm-up + $TimingRuns measured runs per target (no JaCoCo/PIT, runner $TimingRunner)" }
    else                   { Write-Host "Phase 2 : skipped (use -TimingRuns 20)" }
    Write-Host "Report  : $RunDir  (overwritten, last run only)"
    Write-Host "Logs    : $WorkDir"
    Write-Host ""

    # ---- phase 1: JaCoCo + PIT (quality)
    $i = 0
    foreach ($p in $plan) {
        $i++
        if ($TimingOnly) {
            $p.Summary = [pscustomobject][ordered]@{
                'RunTimestamp' = $RunStamp; 'Scope' = $p.Scope; 'Suite' = $p.Suite; 'Tag' = $p.Tag
                'FocusPackage' = $(if ($p.Pkg) { $p.Pkg } else { '(all)' })
                'Status'       = 'TIMING_ONLY'
                'ReportDir'    = $p.Rel
            }
            continue
        }
        if ($i -eq 1) {
            Write-Host "== Phase 1: coverage + mutation (PIT threads=$PitThreads unitSize=$PitUnitSize timeoutConstant=${PitTimeoutMs}ms)" -ForegroundColor Cyan
            # clean + compile ONCE; every run then only re-runs the tests, JaCoCo and PIT
            $cl = Invoke-Maven @('-B', '-ntp', 'clean', 'test-compile') (P $WorkDir 'compile.log')
            if ($cl.Exit -ne 0) { throw "Compilation failed, see $(P $WorkDir 'compile.log')" }
        }
        Write-Host ("[{0}/{1}] {2,-55} " -f $i, $plan.Count, $p.Label) -NoNewline

        $res = Invoke-AnalysisRun -Scope $p.Scope -Suite $p.Suite -Tag $p.Tag -TestFqcn $p.Fqcn `
                                  -FocusPackage $p.Pkg -OutDir $p.Out -LogDir $p.Log
        $p.Summary    = $res.Summary
        $p.Details    = $res.Details
        $p.Undetected = $res.Undetected

        Write-ResultMd 'IN PROGRESS'    # after every run, so partial results survive an interruption
    }

    # ---- phase 2: timing (no JaCoCo, no PIT, N repetitions)
    if ($TimingRuns -gt 0) {
        Write-Host ""
        Write-Host "== Phase 2: timing ($WarmupRuns warm-up + $TimingRuns runs per target, no JaCoCo/PIT)" -ForegroundColor Cyan
        # compile once; every repetition then only runs the tests
        $cl = Invoke-Maven @('-B', '-ntp', 'test-compile', '-Djacoco.skip=true') (P $WorkDir 'timing-compile.log')
        if ($cl.Exit -ne 0) { throw "Compilation failed before the timing phase, see $(P $WorkDir 'timing-compile.log')" }
        if ($TimingRunner -eq 'Direct') { $Direct = Initialize-DirectRunner $ProjectRoot $WorkDir }

        $i = 0
        foreach ($p in $plan) {
            $i++
            Write-Host ("[{0}/{1}] {2,-45} " -f $i, $plan.Count, $p.Label) -NoNewline
            $t = Invoke-TimingRuns -Scope $p.Scope -Suite $p.Suite -Tag $p.Tag -TestFqcn $p.Fqcn -LogDir $p.Log
            foreach ($kv in $t.Stats.GetEnumerator()) {
                $p.Summary | Add-Member -NotePropertyName $kv.Key -NotePropertyValue $kv.Value -Force
            }
            Write-ResultMd 'IN PROGRESS'
        }
    }

    Write-ResultMd 'COMPLETE'
    $summaries = @($plan | ForEach-Object { $_.Summary })

    Write-Host ""
    if (-not $TimingOnly) {
        Write-Host "Coverage + mutation (phase 1):" -ForegroundColor Cyan
        $summaries | Format-Table Scope, Suite, Tag, Status, Tests,
            @{ n = 'Line%';   e = { $_.'Line%' } },
            @{ n = 'Branch%'; e = { $_.'Branch%' } },
            @{ n = 'Mut%';    e = { $_.'MutationScore%' } },
            @{ n = 'Str%';    e = { $_.'TestStrength%' } },
            @{ n = 'Tool(s)'; e = { $_.ToolingTimeSec } } -AutoSize | Out-Host
    }
    if ($TimingRuns -gt 0) {
        Write-Host "Test execution time (phase 2, nanoTime, $TimingRuns runs, no JaCoCo/PIT):" -ForegroundColor Cyan
        $summaries | Format-Table Scope, Suite, Tag,
            @{ n = 'Status';     e = { $_.TimingStatus } },
            @{ n = 'Tests';      e = { $_.TimingTests } },
            @{ n = 'N';          e = { $_.TimingRuns } },
            @{ n = 'Median(ms)'; e = { $_.NanoMedianMs } },
            @{ n = 'IQR(ms)';    e = { $_.NanoIqrMs } },
            @{ n = 'Min(ms)';    e = { $_.NanoMinMs } },
            @{ n = 'Max(ms)';    e = { $_.NanoMaxMs } },
            @{ n = 'ms/test';    e = { $_.NanoMsPerTest } } -AutoSize | Out-Host
    }
    Write-Host "Done. Open: $(P $RunDir 'result.md')" -ForegroundColor Cyan
    Write-Host "Maven logs of this run (not part of the report): $WorkDir"
    $global:LASTEXITCODE = 0   # test failures (e.g. known-bug) are reported above, not as a script failure
}
catch {
    # leave a truthful result.md behind: the report folder must never look complete when it is not
    if ($ReportReady) { try { Write-ResultMd "FAILED - $($_.Exception.Message)" } catch { } }
    throw
}
finally {
    Pop-Location
}
