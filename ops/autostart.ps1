<#
.SYNOPSIS
  Starts the planner at logon through start-planner.bat. No Administrator needed.

.DESCRIPTION
  A Task Scheduler task for the current user, triggered at their logon after a
  short delay. It starts the jar already built in target\ (--no-build), so a
  reboot brings back exactly the version that was running; a code change still
  goes through start-planner.bat by hand. Output goes to
  ~/.financial-planning/autostart.log; the server's own log stays planner.log.

  Re-running replaces the task. -Remove deletes it.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File ops\autostart.ps1
  powershell -ExecutionPolicy Bypass -File ops\autostart.ps1 -Remove
#>
param(
    [int] $DelaySeconds = 60,
    [switch] $Remove
)

$ErrorActionPreference = 'Stop'
$name = 'Financial Planner'
$repo = Split-Path -Parent $PSScriptRoot
$bat = Join-Path $repo 'start-planner.bat'
$log = Join-Path $env:USERPROFILE '.financial-planning\autostart.log'
$user = "$env:USERDOMAIN\$env:USERNAME"

if (Get-ScheduledTask -TaskName $name -ErrorAction SilentlyContinue) {
    Unregister-ScheduledTask -TaskName $name -Confirm:$false
}
if ($Remove) {
    Write-Host "Removed the '$name' task."
    exit 0
}
if (-not (Test-Path $bat)) {
    Write-Host "Not found: $bat"
    exit 1
}

$trigger = New-ScheduledTaskTrigger -AtLogOn -User $user
$trigger.Delay = 'PT' + $DelaySeconds + 'S'
# By full path: Task Scheduler sets NoDefaultCurrentDirectoryInExePath, so cmd will not resolve a .bat from its directory.
$action = New-ScheduledTaskAction -Execute 'cmd.exe' `
    -Argument "/c `"`"$bat`" --no-build --no-browser > `"$log`" 2>&1`"" -WorkingDirectory $repo
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable `
    -ExecutionTimeLimit (New-TimeSpan -Minutes 15) -MultipleInstances IgnoreNew
$principal = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited

Register-ScheduledTask -TaskName $name -Trigger $trigger -Action $action -Settings $settings -Principal $principal `
    -Description "Runs $bat --no-build at logon. Installed by ops\autostart.ps1." | Out-Null

Write-Host "Task '$name' runs start-planner.bat ${DelaySeconds}s after $user logs on; output in $log."
