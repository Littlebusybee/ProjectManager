<#
.SYNOPSIS
    Uninstall the PrjMngBOM background task.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\uninstall-task.ps1

.EXAMPLE
    .\uninstall-task.ps1 -RemoveData        # also delete data and the program directory (irreversible)
#>
[CmdletBinding()]
param(
    [string]$InstallDir = "$env:ProgramData\pmb",
    [string]$TaskName = 'PrjMngBOM',
    [int]$Port = 8080,
    [switch]$RemoveData
)

$ErrorActionPreference = 'Stop'

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "[error] Administrator rights are required." -ForegroundColor Red
    exit 1
}

if (Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue) {
    Write-Host "==> stopping and removing task $TaskName" -ForegroundColor Cyan
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 3
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
    Write-Host "==> task removed" -ForegroundColor Cyan
} else {
    Write-Host "==> task does not exist, skipped" -ForegroundColor Yellow
}

Remove-NetFirewallRule -DisplayName "PrjMngBOM ($Port)" -ErrorAction SilentlyContinue

if ($RemoveData) {
    Write-Host "==> deleting the install directory (including data): $InstallDir" -ForegroundColor Yellow
    Remove-Item $InstallDir -Recurse -Force -ErrorAction SilentlyContinue
    Write-Host "==> deleted" -ForegroundColor Cyan
} else {
    Write-Host "==> data kept: $InstallDir\data (add -RemoveData to delete it)" -ForegroundColor Yellow
}

Write-Host "done." -ForegroundColor Green
