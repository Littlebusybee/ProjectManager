<#
.SYNOPSIS
    Stops the running ProjectManager instance so the installer can replace its files.

.DESCRIPTION
    Called by the installer before files are copied. Ends the scheduled task, stops a service of the
    same name, then waits until the jar in the application directory is no longer locked, killing a
    stray java process started from that directory if it does not exit by itself. Data is untouched.

    Exit code 0: the files can be replaced. Exit code 1: something still holds them.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File stop-instance.ps1 -AppDir "C:\Program Files\ProjectManager"
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$AppDir,
    [string]$TaskName = 'ProjectManager',
    [int]$TimeoutSec = 90
)

$ErrorActionPreference = 'Continue'
$AppDir = $AppDir.TrimEnd('\')
$JarPath = Join-Path $AppDir 'pmb.jar'

function Step([string]$msg) { Write-Host $msg }

# A file that can be opened for write with no sharing is held by nothing: that is the only reliable
# test on Windows, where a running java.exe keeps its jar open.
function Test-Locked([string]$path) {
    if (-not (Test-Path -LiteralPath $path)) { return $false }
    try {
        $fs = [IO.File]::Open($path, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
        $fs.Close()
        $fs.Dispose()
        return $false
    } catch {
        return $true
    }
}

# Any java started from this directory: the command line names the jar, or the executable lives in the
# bundled runtime. The 8.3 short path is checked too, because a task may store the short form.
$ShortDir = ''
try { $ShortDir = (New-Object -ComObject Scripting.FileSystemObject).GetFolder($AppDir).ShortPath } catch { }
$RuntimeBin = Join-Path $AppDir 'runtime\bin'

function Get-InstanceProcesses {
    Get-CimInstance Win32_Process -Filter "Name = 'java.exe' OR Name = 'javaw.exe'" -ErrorAction SilentlyContinue |
        Where-Object {
            $cmd = $_.CommandLine
            $exe = $_.ExecutablePath
            ($cmd -and ($cmd.IndexOf($AppDir, [StringComparison]::OrdinalIgnoreCase) -ge 0)) -or
            ($cmd -and $ShortDir -and ($cmd.IndexOf($ShortDir, [StringComparison]::OrdinalIgnoreCase) -ge 0)) -or
            ($exe -and ($exe.IndexOf($RuntimeBin, [StringComparison]::OrdinalIgnoreCase) -ge 0))
        }
}

if (-not (Test-Locked $JarPath)) {
    Step "nothing is using $JarPath, the files can be replaced"
    exit 0
}

Step "stopping the running instance in $AppDir"

# 1. the scheduled task, plus any other task whose action launches from this directory
if (Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue) {
    Step "ending task $TaskName"
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
}
Get-ScheduledTask -ErrorAction SilentlyContinue | Where-Object {
    $task = $_
    $task.Actions | Where-Object { $_.Arguments -and ($_.Arguments.IndexOf($AppDir, [StringComparison]::OrdinalIgnoreCase) -ge 0) }
} | ForEach-Object {
    Step "ending task $($_.TaskName)"
    Stop-ScheduledTask -TaskName $_.TaskName -TaskPath $_.TaskPath -ErrorAction SilentlyContinue
}

# 2. a service registered under the same name, from an older script-based install
& sc.exe query $TaskName *> $null
if ($LASTEXITCODE -eq 0) {
    Step "stopping service $TaskName"
    & sc.exe stop $TaskName *> $null
}

# 3. wait for the jar to be released; after a few seconds terminate what is left
$Deadline = (Get-Date).AddSeconds($TimeoutSec)
$ForceAt = (Get-Date).AddSeconds(10)
$Forced = $false
while ((Get-Date) -lt $Deadline) {
    if (-not (Test-Locked $JarPath)) {
        Step 'the instance is stopped'
        exit 0
    }
    if (-not $Forced -and (Get-Date) -ge $ForceAt) {
        $procs = @(Get-InstanceProcesses)
        foreach ($p in $procs) {
            Step "terminating pid $($p.ProcessId)"
            Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue
        }
        $Forced = $true
    }
    Start-Sleep -Milliseconds 800
}

if (-not (Test-Locked $JarPath)) {
    Step 'the instance is stopped'
    exit 0
}

foreach ($p in @(Get-InstanceProcesses)) { Step "still running: pid $($p.ProcessId)" }
Step "the file is still in use: $JarPath"
exit 1
