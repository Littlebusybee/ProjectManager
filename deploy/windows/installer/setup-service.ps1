<#
.SYNOPSIS
    Registers ProjectManager as a Windows background service and applies the administrator password.
    Called by the installer (ProjectManager-Setup-*.exe); can also be re-run by hand to repair the service.

.DESCRIPTION
    Files live in the application directory (JRE included, no system Java required).
    Data and logs live under %ProgramData%\ProjectManager and survive upgrades.
    The service runs as SYSTEM through Task Scheduler, starts at boot and restarts on failure.

.PARAMETER PassFile
    UTF-8 file holding the initial administrator password. It is deleted as soon as it is applied.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File setup-service.ps1 -AppDir "C:\Program Files\ProjectManager" `
        -DataDir "C:\ProgramData\ProjectManager" -Port 8080 -PassFile "C:\Temp\pwd.txt"
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$AppDir,
    [Parameter(Mandatory = $true)][string]$DataDir,
    [int]$Port = 8080,
    [string]$PassFile = '',
    [string]$TaskName = 'ProjectManager',
    [switch]$NoFirewall
)

$ErrorActionPreference = 'Stop'

# ---------- logging ----------
$LogDir = Join-Path $DataDir 'logs'
New-Item -ItemType Directory -Force -Path $DataDir, $LogDir | Out-Null
$InstallLog = Join-Path $LogDir 'install.log'
function Log([string]$msg, [string]$color = 'Gray') {
    $line = '[{0}] {1}' -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $msg
    Add-Content -LiteralPath $InstallLog -Value $line -Encoding UTF8
    Write-Host $line -ForegroundColor $color
}
function Fail([string]$msg) {
    Log "[error] $msg" 'Red'
    @{ ok = $false; message = $msg; port = $Port } | ConvertTo-Json |
        Set-Content -LiteralPath (Join-Path $LogDir 'install-result.json') -Encoding UTF8
    exit 1
}

Log "=== ProjectManager setup started (app=$AppDir, data=$DataDir, port=$Port) ==="

# ---------- 1. prerequisites ----------
$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Fail 'Administrator rights are required to register the service.'
}

$JavaExe = Join-Path $AppDir 'runtime\bin\java.exe'
$JarPath = Join-Path $AppDir 'pmb.jar'
if (-not (Test-Path -LiteralPath $JavaExe)) { Fail "Bundled runtime not found: $JavaExe" }
if (-not (Test-Path -LiteralPath $JarPath)) { Fail "Application jar not found: $JarPath" }

if ($Port -lt 1024 -or $Port -gt 65535) { Fail "Port $Port is out of range (1024-65535)." }
$busy = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($busy) {
    $owner = (Get-Process -Id ($busy | Select-Object -First 1 -ExpandProperty OwningProcess) -ErrorAction SilentlyContinue).ProcessName
    Fail "Port $Port is already in use by '$owner'. Choose another port and run the installer again."
}

# ---------- 2. directories ----------
foreach ($d in @($DataDir, $LogDir)) {
    if (-not (Test-Path -LiteralPath $d)) { New-Item -ItemType Directory -Path $d -Force | Out-Null }
}
# SYSTEM runs the service; administrators keep full access; normal users do not need file access.
& icacls.exe $DataDir /grant '*S-1-5-18:(OI)(CI)F' /grant '*S-1-5-32-544:(OI)(CI)F' /T /Q | Out-Null
Log "data directory ready: $DataDir"

$dbExisted = Test-Path -LiteralPath (Join-Path $DataDir 'prjmngbom.db')

# ---------- 3. scheduled task ----------
$appLog = Join-Path $LogDir 'pmb.log'
$argLine = '-Xms128m -Xmx512m -XX:+UseSerialGC -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai ' +
           "-Dlogging.file.name=`"$appLog`" " +
           "-DPMB_PORT=$Port -DPMB_HOST=0.0.0.0 -DPMB_PROFILE=sqlite -DPMB_DEMO=true " +
           "-DPMB_DATA_DIR=`"$DataDir`" " +
           "-jar `"$JarPath`""

$action = New-ScheduledTaskAction -Execute $JavaExe -Argument $argLine -WorkingDirectory $AppDir
$trigger = New-ScheduledTaskTrigger -AtStartup
$taskPrincipal = New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries `
    -StartWhenAvailable -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1) `
    -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew

if (Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue) {
    Log "existing service found, restarting it"
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 2
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
}
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Principal $taskPrincipal `
    -Settings $settings -Description 'Project management with BOM cost accounting' | Out-Null
Log 'service registered (SYSTEM, starts at boot, restarts on failure)' 'Green'

Start-ScheduledTask -TaskName $TaskName
Log 'service starting, waiting for the web interface...'

# ---------- 4. health check ----------
$url = "http://127.0.0.1:$Port/api/auth/me"
$up = $false
for ($i = 0; $i -lt 45; $i++) {
    Start-Sleep -Seconds 2
    try {
        if ((Invoke-WebRequest $url -UseBasicParsing -TimeoutSec 5).StatusCode -eq 200) { $up = $true; break }
    } catch { }
}
if (-not $up) {
    Log 'the service did not answer within 90 seconds; see logs\pmb.log' 'Yellow'
    Get-Content -LiteralPath $appLog -Tail 20 -Encoding UTF8 -ErrorAction SilentlyContinue | Out-Null
    Fail "The service did not start. Check $appLog"
}
Log 'web interface is up' 'Green'

# ---------- 5. administrator password ----------
$pwdState = 'kept'
$pwdNote = ''
if ($dbExisted) {
    $pwdState = 'kept'
    $pwdNote = 'Existing data found: the current password was kept.'
    Log 'existing database detected, password left unchanged' 'Yellow'
    if ($PassFile -and (Test-Path -LiteralPath $PassFile)) { Remove-Item -LiteralPath $PassFile -Force -ErrorAction SilentlyContinue }
}
elseif ($PassFile -and (Test-Path -LiteralPath $PassFile)) {
    $raw = Get-Content -LiteralPath $PassFile -Raw -Encoding UTF8
    $newPwd = $raw.Trim()
    Remove-Item -LiteralPath $PassFile -Force -ErrorAction SilentlyContinue
    if ($newPwd.Length -ge 8) {
        try {
            $session = $null
            $login = Invoke-WebRequest "http://127.0.0.1:$Port/api/auth/login" -Method Post `
                -ContentType 'application/json; charset=utf-8' `
                -Body ([Text.Encoding]::UTF8.GetBytes((@{ username = 'admin'; password = 'admin123' } | ConvertTo-Json -Compress))) `
                -SessionVariable session -UseBasicParsing -TimeoutSec 20
            if ($login.StatusCode -eq 200) {
                $body = @{ old_password = 'admin123'; new_password = $newPwd } | ConvertTo-Json -Compress
                $r = Invoke-WebRequest "http://127.0.0.1:$Port/api/auth/password" -Method Post `
                    -ContentType 'application/json; charset=utf-8' `
                    -Body ([Text.Encoding]::UTF8.GetBytes($body)) -WebSession $session -UseBasicParsing -TimeoutSec 20
                if ($r.StatusCode -eq 200) {
                    $pwdState = 'set'
                    $pwdNote = 'Administrator password applied.'
                    Log 'administrator password applied' 'Green'
                }
            }
        } catch {
            $code = ''
            try { $code = [int]$_.Exception.Response.StatusCode } catch { }
            if ($code -eq 401) {
                $pwdState = 'kept'
                $pwdNote = 'The default password was already changed earlier; the existing password was kept.'
                Log 'default password is no longer valid, existing password kept' 'Yellow'
            } else {
                $pwdState = 'failed'
                $pwdNote = "Password could not be set automatically ($($_.Exception.Message)). Sign in with admin / admin123 and change it."
                Log "password step failed: $($_.Exception.Message)" 'Yellow'
            }
        }
    } else {
        $pwdState = 'failed'
        $pwdNote = 'The supplied password is shorter than 8 characters; sign in with admin / admin123 and change it.'
        Log 'password too short, skipped' 'Yellow'
    }
}

# ---------- 6. firewall ----------
if (-not $NoFirewall) {
    try {
        $ruleName = "ProjectManager ($Port)"
        Remove-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue
        New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP -LocalPort $Port `
            -Action Allow -Profile Domain,Private -Description 'Project management with BOM cost accounting' | Out-Null
        Log "firewall opened for TCP $Port (domain/private networks)"
    } catch {
        Log "firewall rule skipped: $($_.Exception.Message)" 'Yellow'
    }
}

# ---------- 7. result ----------
$ips = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } |
    Select-Object -ExpandProperty IPAddress)
@{
    ok           = $true
    port         = $Port
    password     = $pwdState
    note         = $pwdNote
    url          = "http://127.0.0.1:$Port"
    lan          = $ips
    app_dir      = $AppDir
    data_dir     = $DataDir
    task_name    = $TaskName
} | ConvertTo-Json -Depth 3 | Set-Content -LiteralPath (Join-Path $LogDir 'install-result.json') -Encoding UTF8

Log '=== setup finished successfully ===' 'Green'
exit 0
