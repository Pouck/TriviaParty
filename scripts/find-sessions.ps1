<#
.SYNOPSIS
  Lists the Claude sessions running on this computer, with the address to message each one.
.DESCRIPTION
  Reads ~/.claude/sessions/<pid>.json (one file per running session), drops files whose process is gone
  or whose message pipe no longer exists, and prints name, session id, status, last activity and the
  `uds:` address that SendMessage accepts. Read-only.
  -Self <session id> marks the calling session (a session cannot message itself).
  -Match <text> keeps sessions whose name, id or project folder contains the text.
#>
param([string]$Self, [string]$Match)

$dir = Join-Path $HOME '.claude\sessions'
if (-not (Test-Path $dir)) { Write-Output "No session folder at $dir"; exit 1 }
$pipes = @(Get-ChildItem '\\.\pipe\' -ErrorAction SilentlyContinue | ForEach-Object Name)
$rows = foreach ($file in Get-ChildItem $dir -Filter '*.json') {
    $s = Get-Content $file.FullName -Raw | ConvertFrom-Json
    $alive = [bool](Get-Process -Id $s.pid -ErrorAction SilentlyContinue)
    $pipeName = if ($s.messagingSocketPath) { ($s.messagingSocketPath -replace '^\\\\\.\\pipe\\', '') } else { '' }
    $listening = $pipeName -and ($pipes -contains $pipeName)
    $updated = if ($s.updatedAt) { [DateTimeOffset]::FromUnixTimeMilliseconds([int64]$s.updatedAt).LocalDateTime } else { $null }
    $transcript = Join-Path $HOME ".claude\projects\$(($s.cwd -replace '[:\\/]', '-'))\$($s.sessionId).jsonl"
    [pscustomobject]@{
        Name = $s.name; SessionId = $s.sessionId; Pid = $s.pid; Status = $s.status; Updated = $updated
        Folder = $s.cwd; Alive = $alive; Reachable = ($alive -and $listening)
        Address = if ($s.messagingSocketPath) { "uds:$($s.messagingSocketPath)" } else { $null }
        Transcript = $transcript; IsSelf = ($Self -and $s.sessionId -eq $Self)
    }
}
if ($Match) { $rows = $rows | Where-Object { "$($_.Name) $($_.SessionId) $($_.Folder)" -like "*$Match*" } }
foreach ($r in $rows | Sort-Object Updated -Descending) {
    $tag = if ($r.IsSelf) { ' (THIS SESSION)' } elseif ($r.Reachable) { '' } else { ' (NOT RUNNING: ignore)' }
    Write-Output "$($r.Name)$tag"
    Write-Output "  id:      $($r.SessionId)   pid $($r.Pid)   $($r.Status)   last activity $($r.Updated)"
    Write-Output "  folder:  $($r.Folder)"
    if ($r.Reachable -and -not $r.IsSelf) { Write-Output "  send to: $($r.Address)" }
}
