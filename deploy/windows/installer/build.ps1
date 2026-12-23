<#
.SYNOPSIS
    Builds dist\ProjectManager-Setup-<version>.exe : bundles a trimmed JRE, the application jar and the
    installer scripts, then compiles the Inno Setup script.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File build.ps1
    powershell -ExecutionPolicy Bypass -File build.ps1 -JdkHome 'C:\Program Files\Java\jdk-17' `
        -JarPath '..\..\..\target\pmb.jar' -Iscc 'C:\Program Files (x86)\Inno Setup 6\ISCC.exe'
#>
[CmdletBinding()]
param(
    [string]$JdkHome = '',
    [string]$JarPath = '',
    [string]$Iscc = '',
    [switch]$SkipJre
)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Resolve-Path (Join-Path $here '..\..\..')
$stage = Join-Path $here 'stage'
$dist = Join-Path $root 'dist'

function Find-First($paths) {
    foreach ($p in $paths) { if ($p -and (Test-Path -LiteralPath $p)) { return (Resolve-Path -LiteralPath $p).Path } }
    return $null
}

# ---------- JDK (jlink) ----------
if (-not $SkipJre) {
    if (-not $JdkHome) {
        $candidates = New-Object System.Collections.Generic.List[string]
        if ($env:JAVA_HOME) { $candidates.Add($env:JAVA_HOME) }
        $candidates.Add('F:\DouBaoProject\_pack\jdk17\jdk-17.0.21.1+2')
        foreach ($base in @('C:\Program Files\Eclipse Adoptium', 'C:\Program Files\Java')) {
            if (Test-Path $base) {
                Get-ChildItem $base -Directory -ErrorAction SilentlyContinue |
                    Where-Object { $_.Name -like 'jdk-17*' -or $_.Name -like 'jdk17*' } |
                    ForEach-Object { $candidates.Add($_.FullName) }
            }
        }
        $JdkHome = $candidates | Where-Object { Test-Path -LiteralPath (Join-Path $_ 'bin\jlink.exe') } | Select-Object -First 1
    }
    $jlink = Join-Path $JdkHome 'bin\jlink.exe'
    if (-not (Test-Path -LiteralPath $jlink)) {
        throw "jlink not found under '$JdkHome'. A full JDK (not a JRE) is required. Pass -JdkHome."
    }
    Write-Host "==> jlink from $JdkHome"
    if (Test-Path -LiteralPath (Join-Path $stage 'runtime')) { Remove-Item -LiteralPath (Join-Path $stage 'runtime') -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $stage | Out-Null
    $modules = 'java.base,java.compiler,java.desktop,java.instrument,java.logging,java.management,' +
               'java.naming,java.net.http,java.prefs,java.rmi,java.scripting,java.security.jgss,' +
               'java.security.sasl,java.sql,java.sql.rowset,java.transaction.xa,java.xml,java.xml.crypto,' +
               'jdk.crypto.cryptoki,jdk.crypto.ec,jdk.unsupported,jdk.zipfs,jdk.management'
    & $jlink --add-modules $modules --strip-debug --no-header-files --no-man-pages --compress=2 `
        --output (Join-Path $stage 'runtime')
    if ($LASTEXITCODE -ne 0) { throw 'jlink failed' }
}

# ---------- application jar ----------
if (-not $JarPath) {
    $JarPath = Find-First @(
        (Join-Path $root 'target\pmb.jar'),
        (Join-Path $root 'pmb.jar')
    )
}
if (-not $JarPath) { throw 'pmb.jar not found. Run "mvn -DskipTests package" first, or pass -JarPath.' }
Copy-Item -LiteralPath $JarPath -Destination (Join-Path $stage 'pmb.jar') -Force
Write-Host ("==> jar: {0} ({1:N1} MB)" -f $JarPath, ((Get-Item $JarPath).Length / 1MB))

# ---------- icon ----------
Copy-Item -LiteralPath (Join-Path $here 'app.ico') -Destination (Join-Path $stage 'app.ico') -Force

# ---------- compile ----------
if (-not $Iscc) {
    $Iscc = Find-First @(
        'F:\DouBaoProject\_pack\InnoSetup\ISCC.exe',
        'C:\Program Files (x86)\Inno Setup 6\ISCC.exe',
        'C:\Program Files\Inno Setup 6\ISCC.exe'
    )
}
if (-not $Iscc) { throw 'ISCC.exe (Inno Setup 6) not found. Install Inno Setup or pass -Iscc.' }

New-Item -ItemType Directory -Force -Path $dist | Out-Null
Write-Host "==> compiling installer"
& $Iscc (Join-Path $here 'ProjectManager.iss')
if ($LASTEXITCODE -ne 0) { throw 'ISCC failed' }

$exe = Get-ChildItem $dist -Filter 'ProjectManager-Setup-*.exe' | Sort-Object LastWriteTime -Descending | Select-Object -First 1
Write-Host ("==> done: {0} ({1:N1} MB)" -f $exe.FullName, ($exe.Length / 1MB)) -ForegroundColor Green
