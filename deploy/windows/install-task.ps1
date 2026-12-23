<#
.SYNOPSIS
    Install PrjMngBOM as a resident Windows background service: starts at boot, no window, restarts on crash.

.DESCRIPTION
    Uses the built-in Task Scheduler, so no third-party component (WinSW, NSSM) is downloaded.
    Both the application and its data live in the install directory; the application writes its own
    log and rotates it at 10 MB.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\install-task.ps1

.EXAMPLE
    .\install-task.ps1 -Port 8090 -InstallDir 'D:\pmb'

.EXAMPLE
    .\install-task.ps1 -JarPath 'D:\upload\pmb.jar'     # no source tree on the server
#>
[CmdletBinding()]
param(
    [int]$Port = 8080,
    [string]$InstallDir = "$env:ProgramData\pmb",
    [string]$DataDir = '',
    [string]$JarPath = '',
    [string]$TaskName = 'PrjMngBOM',
    [switch]$Demo,
    [switch]$NoDemo,
    [switch]$NoFirewall
)

$ErrorActionPreference = 'Stop'

function Say($msg, $color = 'Cyan') { Write-Host "==> $msg" -ForegroundColor $color }
function Fail($msg) { Write-Host "[error] $msg" -ForegroundColor Red; exit 1 }

# ---------- 1. administrator ----------
$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Fail "Administrator rights are required. Right-click PowerShell and choose 'Run as administrator', then run this script again."
}

# ---------- 2. locate Java 17+ ----------
function Get-JavaMajor([string]$exe) {
    # java -version writes to stderr, which throws under ErrorActionPreference=Stop; go through cmd and merge the streams
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = & cmd /c "`"$exe`" -version 2>&1" | Out-String
        if ($out -match 'version "(\d+)(?:\.(\d+))?') {
            $major = [int]$Matches[1]
            if ($major -eq 1 -and $Matches[2]) { return [int]$Matches[2] }   # 1.8.0_xxx
            return $major
        }
    } catch { } finally { $ErrorActionPreference = $prev }
    return 0
}

$candidates = @()
if ($env:JAVA_HOME) { $candidates += (Join-Path $env:JAVA_HOME 'bin\java.exe') }
$cmd = Get-Command java.exe -ErrorAction SilentlyContinue
if ($cmd) { $candidates += $cmd.Source }
foreach ($base in @('C:\Program Files\Java', 'C:\Program Files\Eclipse Adoptium',
                    'C:\Program Files\Microsoft', 'C:\Program Files\Zulu', 'C:\Program Files\BellSoft')) {
    if (Test-Path $base) {
        $candidates += Get-ChildItem $base -Filter 'java.exe' -Recurse -ErrorAction SilentlyContinue |
            Where-Object { $_.FullName -like '*\bin\java.exe' } | Select-Object -ExpandProperty FullName
    }
}

$javaExe = $null; $javaVer = 0
foreach ($c in ($candidates | Where-Object { $_ -and (Test-Path $_) } | Select-Object -Unique)) {
    $v = Get-JavaMajor $c
    if ($v -ge 17) { $javaExe = $c; $javaVer = $v; break }
}
if (-not $javaExe) {
    Fail ("No Java 17 or newer found (required by Spring Boot 3.4; a JRE is enough, no JDK needed).`n" +
          "  Pick either install route:`n" +
          "    winget install EclipseAdoptium.Temurin.17.JRE`n" +
          "    https://adoptium.net/temurin/releases/?version=17  download the Windows x64 .msi`n" +
          "  A portable build can be unzipped to C:\Program Files\Java\jre17, then run this script again.")
}
Say "Java: $javaExe (major $javaVer)"

# ---------- 3. locate the jar ----------
if (-not $JarPath) {
    $here = Split-Path -Parent $MyInvocation.MyCommand.Path
    $root = Split-Path -Parent (Split-Path -Parent $here)      # deploy\windows -> project root
    foreach ($p in @((Join-Path $root 'target\pmb.jar'), (Join-Path $root 'pmb.jar'))) {
        if (Test-Path $p) { $JarPath = $p; break }
    }
}
if (-not $JarPath -or -not (Test-Path $JarPath)) {
    Fail "pmb.jar not found. Run mvn -DskipTests package in the project root, or pass -JarPath."
}
Say "jar: $JarPath ($([math]::Round((Get-Item $JarPath).Length/1MB,1)) MB)"

# ---------- 4. directories ----------
if (-not $DataDir) { $DataDir = Join-Path $InstallDir 'data' }
$LogDir = Join-Path $InstallDir 'logs'
foreach ($d in @($InstallDir, $DataDir, $LogDir)) {
    if (-not (Test-Path $d)) { New-Item -ItemType Directory -Path $d -Force | Out-Null }
}
$targetJar = Join-Path $InstallDir 'pmb.jar'
Copy-Item $JarPath $targetJar -Force
Say "application directory: $InstallDir"
Say "data directory: $DataDir"

# ---------- 5. create the task ----------
$demoFlag = if ($NoDemo) { 'false' } else { 'true' }   # sample data only fills an empty database
$argLine = '-Xms64m -Xmx320m -XX:+UseSerialGC -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai ' +
           "-Dlogging.file.name=`"$LogDir\pmb.log`" " +
           "-DPMB_PORT=$Port -DPMB_HOST=0.0.0.0 -DPMB_PROFILE=sqlite -DPMB_DEMO=$demoFlag " +
           "-DPMB_DATA_DIR=`"$DataDir`" " +
           "-jar `"$targetJar`""

$action = New-ScheduledTaskAction -Execute $javaExe -Argument $argLine -WorkingDirectory $InstallDir
$trigger = New-ScheduledTaskTrigger -AtStartup
$taskPrincipal = New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest
$settings = New-ScheduledTaskSettingsSet `
    -AllowStartIfOnBatteries `
    -DontStopIfGoingOnBatteries `
    -StartWhenAvailable `
    -RestartCount 999 `
    -RestartInterval (New-TimeSpan -Minutes 1) `
    -ExecutionTimeLimit ([TimeSpan]::Zero) `
    -MultipleInstances IgnoreNew

if (Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue) {
    Say "A task with this name already exists; stopping and removing it first" 'Yellow'
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 2
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
}

Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger `
    -Principal $taskPrincipal -Settings $settings -Description 'Project management with BOM cost accounting (PrjMngBOM)' | Out-Null
Say "task registered (SYSTEM account, starts at boot, retries every minute on failure)"

Start-ScheduledTask -TaskName $TaskName
Say "started, waiting for the application..."

# ---------- 6. health check ----------
$url = "http://127.0.0.1:$Port/api/auth/me"
$ok = $false
for ($i = 0; $i -lt 45; $i++) {
    Start-Sleep -Seconds 2
    try {
        if ((Invoke-WebRequest $url -UseBasicParsing -TimeoutSec 5).StatusCode -eq 200) { $ok = $true; break }
    } catch { }
}
if (-not $ok) {
    Write-Host "[warn] did not come up within 90 seconds, check the log: $LogDir\pmb.log" -ForegroundColor Yellow
    Write-Host "       usual causes: port $Port already taken, or the data directory is not writable." -ForegroundColor Yellow
    Get-Content (Join-Path $LogDir 'pmb.log') -Tail 15 -Encoding UTF8 -ErrorAction SilentlyContinue
}

# ---------- 7. firewall ----------
if (-not $NoFirewall) {
    try {
        $ruleName = "PrjMngBOM ($Port)"
        Remove-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue
        New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP -LocalPort $Port `
            -Action Allow -Profile Domain,Private -Description 'Project management with BOM cost accounting' | Out-Null
        Say "firewall opened for $Port (domain/private networks only)"
    } catch {
        Write-Host "[notice] firewall rule not added ($($_.Exception.Message)); local access is unaffected." -ForegroundColor Yellow
    }
}

# ---------- 8. summary ----------
$info = Get-ScheduledTask -TaskName $TaskName | Get-ScheduledTaskInfo
$ips = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } |
    Select-Object -ExpandProperty IPAddress)

Write-Host ""
Write-Host "================ install complete ================" -ForegroundColor Green
Write-Host " task      : $TaskName (state $((Get-ScheduledTask -TaskName $TaskName).State))"
Write-Host " local     : http://127.0.0.1:$Port"
foreach ($ip in $ips) { Write-Host " LAN       : http://${ip}:$Port" }
Write-Host " account   : admin / admin123 (password change forced on first sign-in)"
Write-Host " program   : $InstallDir"
Write-Host " data      : $DataDir"
Write-Host " log       : $LogDir\pmb.log (10 MB rotation)"
Write-Host ""
Write-Host " common commands:" -ForegroundColor Cyan
Write-Host "   Get-ScheduledTask $TaskName | Get-ScheduledTaskInfo     # state / last result"
Write-Host "   Stop-ScheduledTask $TaskName                            # stop"
Write-Host "   Start-ScheduledTask $TaskName                           # start"
Write-Host "   uninstall: .\uninstall-task.ps1"
Write-Host "==================================================" -ForegroundColor Green
