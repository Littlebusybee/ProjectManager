<#
.SYNOPSIS
    Stops and removes the ProjectManager Windows service. Data is kept.

.DESCRIPTION
    Called by the uninstaller. Safe to run by hand.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File uninstall-service.ps1 -Port 8080
#>
[CmdletBinding()]
param(
    [string]$TaskName = 'ProjectManager',
    [int]$Port = 0
)

$ErrorActionPreference = 'Continue'
$DataDir = Join-Path $env:ProgramData 'ProjectManager'
$LogDir = Join-Path $DataDir 'logs'
if (Test-Path -LiteralPath $LogDir) {
    Add-Content -LiteralPath (Join-Path $LogDir 'install.log') -Encoding UTF8 `
        -Value ('[{0}] uninstall: removing service {1}' -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $TaskName)
}

if (Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue) {
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 3
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false -ErrorAction SilentlyContinue
    Write-Host "service $TaskName removed"
}

# Stop a stray java process that was started from this installation, if any.
Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" -ErrorAction SilentlyContinue |
    Where-Object { $_.CommandLine -like '*pmb.jar*' -and $_.CommandLine -like '*ProjectManager*' } |
    ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }

if ($Port -gt 0) {
    Remove-NetFirewallRule -DisplayName "ProjectManager ($Port)" -ErrorAction SilentlyContinue
} else {
    Get-NetFirewallRule -DisplayName 'ProjectManager*' -ErrorAction SilentlyContinue |
        Remove-NetFirewallRule -ErrorAction SilentlyContinue
}

Write-Host "data kept at $DataDir"
exit 0
