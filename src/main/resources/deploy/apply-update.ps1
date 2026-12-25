<#
.SYNOPSIS
    Applies a downloaded update: waits for the running instance to exit, swaps pmb.jar,
    restarts the scheduled task (or the java process), health-checks the new build and
    rolls back to the previous jar when it does not come up.

.DESCRIPTION
    Written and launched by the application itself (System update, Settings page).
    Every run appends to <data>\update\update.log and publishes the outcome to
    <data>\update\last-result.json, which the web UI reads after the restart.
    Keep this file ASCII only: Windows PowerShell 5.1 reads .ps1 as ANSI without a BOM.
#>
[CmdletBinding()]
param(
    [int]$OldPid = 0,
    [string]$JarPath = '',
    [string]$StagedJar = '',
    [string]$TargetVersion = '',
    [string]$TaskName = '',
    [string]$JavaExe = '',
    [string]$WorkDir = '',
    [string]$DataDir = '',
    [int]$Port = 8080,
    [string]$Mode = 'task'
)

$ErrorActionPreference = 'Continue'
$script:AppPid = 0
$UpdateDir = Join-Path $DataDir 'update'
if (-not (Test-Path -LiteralPath $UpdateDir)) { New-Item -ItemType Directory -Path $UpdateDir -Force | Out-Null }
$LogFile = Join-Path $UpdateDir 'update.log'

function Write-Log([string]$m) {
    $line = '[' + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss') + '] ' + $m
    Add-Content -LiteralPath $LogFile -Value $line -Encoding UTF8
}

function Write-Result([bool]$ok, [string]$message) {
    $o = [ordered]@{
        ok      = $ok
        version = $TargetVersion
        at      = (Get-Date -Format 'yyyy-MM-dd HH:mm:ss')
        message = $message
    }
    $o | ConvertTo-Json -Compress | Set-Content -LiteralPath (Join-Path $UpdateDir 'last-result.json') -Encoding UTF8
    Write-Log ('result: ok=' + $ok + ' ' + $message)
}

function Quote-Arg([string]$value) {
    if ($value -match '\s') { return '"' + $value + '"' }
    return $value
}

function Start-App {
    $script:AppPid = 0
    if ($Mode -eq 'task' -and $TaskName) {
        & schtasks.exe /run /tn $TaskName 2>&1 | Out-Null
        if ($LASTEXITCODE -eq 0) { Write-Log ('scheduled task ' + $TaskName + ' started'); return $true }
        Write-Log ('schtasks /run failed with exit code ' + $LASTEXITCODE)
    }
    # The application records how it was started, so its own -D options survive the restart
    $recorded = Join-Path $UpdateDir 'relaunch.json'
    if (Test-Path -LiteralPath $recorded) {
        try {
            $spec = Get-Content -LiteralPath $recorded -Raw -Encoding UTF8 | ConvertFrom-Json
            $exe = [string]$spec.java
            if (-not (Test-Path -LiteralPath $exe)) { $exe = $JavaExe }
            $rawArgs = @($spec.args | Where-Object { $_ -ne $null -and [string]$_ -ne '' })
            if ($exe -and (Test-Path -LiteralPath $exe) -and $rawArgs.Count -gt 0) {
                $list = @()
                foreach ($a in $rawArgs) { $list += (Quote-Arg ([string]$a)) }
                $startIn = [string]$spec.cwd
                if (-not $startIn -or -not (Test-Path -LiteralPath $startIn)) { $startIn = $WorkDir }
                $p = Start-Process -FilePath $exe -ArgumentList $list -WorkingDirectory $startIn -WindowStyle Hidden -PassThru
                $script:AppPid = $p.Id
                Write-Log ('java process started from the recorded command line, pid ' + $p.Id)
                return $true
            }
            Write-Log 'the recorded command line is empty, using the built-in arguments'
        } catch {
            Write-Log ('the recorded command line could not be used: ' + $_.Exception.Message)
        }
    }
    if ($JavaExe -and (Test-Path -LiteralPath $JavaExe)) {
        $javaArgs = @(
            '-Xms128m', '-Xmx512m', '-XX:+UseSerialGC', '-Dfile.encoding=UTF-8',
            (Quote-Arg ('-DPMB_PORT=' + $Port)),
            (Quote-Arg ('-DPMB_DATA_DIR=' + $DataDir)),
            (Quote-Arg ('-Dlogging.file.name=' + (Join-Path $DataDir 'logs\pmb.log'))),
            '-jar', (Quote-Arg $JarPath)
        )
        $p = Start-Process -FilePath $JavaExe -ArgumentList $javaArgs -WorkingDirectory $WorkDir -WindowStyle Hidden -PassThru
        $script:AppPid = $p.Id
        Write-Log ('java process started directly, pid ' + $p.Id)
        return $true
    }
    Write-Log 'no way to start the application was found'
    return $false
}

function Stop-App {
    if ($Mode -eq 'task' -and $TaskName) {
        & schtasks.exe /end /tn $TaskName 2>&1 | Out-Null
        Start-Sleep -Seconds 2
    }
}

function Wait-App([int]$Seconds) {
    $url = 'http://127.0.0.1:' + $Port + '/api/auth/me'
    $deadline = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $deadline) {
        # A build that died on start never answers; no point in waiting out the full window
        if ($script:AppPid -gt 0 -and -not (Get-Process -Id $script:AppPid -ErrorAction SilentlyContinue)) {
            Write-Log ('the started process exited before it answered (pid ' + $script:AppPid + ')')
            return $false
        }
        Start-Sleep -Seconds 2
        try {
            $r = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 4
            if ($r.StatusCode -eq 200) { return $true }
        } catch { }
    }
    return $false
}

Write-Log ('=== update to ' + $TargetVersion + ' starting (old pid ' + $OldPid + ', mode ' + $Mode + ', jar ' + $JarPath + ') ===')

if (-not (Test-Path -LiteralPath $StagedJar)) {
    Write-Result $false 'The downloaded file is missing. Nothing was changed.'
    exit 1
}

# 1. let the old process finish (it exits by itself right after launching this script)
if ($OldPid -gt 0) {
    $deadline = (Get-Date).AddSeconds(150)
    while ((Get-Date) -lt $deadline) {
        if (-not (Get-Process -Id $OldPid -ErrorAction SilentlyContinue)) { break }
        Start-Sleep -Milliseconds 500
    }
    if (Get-Process -Id $OldPid -ErrorAction SilentlyContinue) {
        Write-Log 'the old process is still running, stopping it'
        Stop-Process -Id $OldPid -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 3
    }
}

# 2. swap the jar, keeping the previous one for rollback
$backup = $JarPath + '.previous'
$replaced = $false
for ($i = 1; $i -le 12; $i++) {
    try {
        Copy-Item -LiteralPath $JarPath -Destination $backup -Force -ErrorAction Stop
        Copy-Item -LiteralPath $StagedJar -Destination $JarPath -Force -ErrorAction Stop
        $replaced = $true
        break
    } catch {
        Write-Log ('replace attempt ' + $i + ' failed: ' + $_.Exception.Message)
        Start-Sleep -Seconds 2
    }
}

if (-not $replaced) {
    Write-Log 'the jar could not be replaced, starting the current version again'
    Start-App | Out-Null
    Write-Result $false 'The application folder is not writable. Run the installer as administrator, or replace pmb.jar by hand.'
    exit 1
}
Write-Log 'jar replaced'

# 3. start the new build and wait for it
Start-App | Out-Null
if (Wait-App 120) {
    Write-Log ('version ' + $TargetVersion + ' is answering')
    Remove-Item -LiteralPath $StagedJar -Force -ErrorAction SilentlyContinue
    Write-Result $true ('Updated to ' + $TargetVersion + '.')
    exit 0
}

# 4. no answer: put the previous jar back
Write-Log 'the new build did not answer, rolling back'
Stop-App
try {
    Copy-Item -LiteralPath $backup -Destination $JarPath -Force -ErrorAction Stop
    Write-Log 'previous jar restored'
} catch {
    Write-Log ('rollback copy failed: ' + $_.Exception.Message)
}
# drop the rejected download so a retry does not pile up jars in the data folder
Remove-Item -LiteralPath $StagedJar -Force -ErrorAction SilentlyContinue
Start-App | Out-Null
if (Wait-App 120) {
    Write-Result $false ('Update to ' + $TargetVersion + ' failed, the previous version was restored. See update.log.')
} else {
    Write-Result $false 'Nothing is answering after the update attempt. Check update.log and pmb.log.'
}
exit 1
