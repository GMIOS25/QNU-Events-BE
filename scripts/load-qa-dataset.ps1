<#
.SYNOPSIS
    One-click loader, verifier, evidence-stub provisioner, and JMeter CSV aligner
    for the QNU-Events Sprint 2 synthetic QA Seed Dataset (QE-85 / Subsumed QE-27).

.DESCRIPTION
    Executes against Docker PostgreSQL 17 (QNU-Events-BE/compose.yaml):
      1. Optionally resets QA-seeded rows (scripts/reset-qa-dataset.sql).
      2. Applies idempotent synthetic QA seed (scripts/seed-qa-dataset.sql):
         >= 3,000 synthetic students (0 real PII), >= 30,000 operational records,
         all 5 roles with active BCS/CVHT class assignments, preserving DemoDataSeeder.
      3. Runs strict DB invariant & volume verification (scripts/verify-qa-dataset.sql).
      4. Provisions genuine decodable JPEG/PNG stub files into APP_STORAGE_EVIDENCE_DIR
         (./data/evidence) matching every seeded attendance_evidences.storage_key.
      5. Regenerates src/test/AutomationTest/JMeterTest/data/perf_students.csv directly
         from the 3,000 active QA-seeded students (qa_sv_0001..qa_sv_3000).

.EXAMPLE
    .\scripts\load-qa-dataset.ps1
    .\scripts\load-qa-dataset.ps1 -VerifyOnly
    .\scripts\load-qa-dataset.ps1 -Reset
    .\scripts\load-qa-dataset.ps1 -ResetOnly
#>
param(
    [switch]$Reset,
    [switch]$ResetOnly,
    [switch]$VerifyOnly,
    [string]$EvidenceDir = "",
    [bool]$GenerateJMeterCsv = $true,
    [string]$DbUser = "qnu_events",
    [string]$DbName = "qnu_events",
    [string]$DemoPassword = "Demo@12345",
    [string]$ComposeService = "postgres"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$beRoot = (Resolve-Path (Join-Path $scriptDir "..")).Path
$composeFile = Join-Path $beRoot "compose.yaml"
$seedSql = Join-Path $scriptDir "seed-qa-dataset.sql"
$resetSql = Join-Path $scriptDir "reset-qa-dataset.sql"
$verifySql = Join-Path $scriptDir "verify-qa-dataset.sql"
$jmeterCsvPath = Join-Path $beRoot "src\test\AutomationTest\JMeterTest\data\perf_students.csv"

if ([string]::IsNullOrWhiteSpace($EvidenceDir)) {
    if (-not [string]::IsNullOrWhiteSpace($env:APP_STORAGE_EVIDENCE_DIR)) {
        if ([System.IO.Path]::IsPathRooted($env:APP_STORAGE_EVIDENCE_DIR)) {
            $EvidenceDir = $env:APP_STORAGE_EVIDENCE_DIR
        } else {
            $EvidenceDir = Join-Path $beRoot $env:APP_STORAGE_EVIDENCE_DIR
        }
    } else {
        $EvidenceDir = Join-Path $beRoot "data\evidence"
    }
}

# Genuine decodable JPEG (64x64, 714 bytes, magic FF D8 FF E0) and PNG (4x4, 125 bytes, magic 89 50 4E 47)
# Validated against EvidenceFileValidator (magic bytes + ImageIO decode + naturalWidth > 0).
$StubJpegBase64 = "/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAMCAgMCAgMDAwMEAwMEBQgFBQQEBQoHBwYIDAoMDAsKCwsNDhIQDQ4RDgsLEBYQERMUFRUVDA8XGBYUGBIUFRT/2wBDAQMEBAUEBQkFBQkUDQsNFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBT/wAARCABAAEADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD5aooor+oz86CiiigAooooAKKKKACiiigD9+KKKK/lw/RQooooA/Aeiiiv6jPzoKKKKAP34ooor+XD9FCiiigD8B6KKK/qM/OgooooAKKKKACiiigAooooA//Z"
$StubPngBase64 = "iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAYAAACp8Z5+AAAAAXNSR0IArs4c6QAAAARnQU1BAACxjwv8YQUAAAAJcEhZcwAADsMAAA7DAcdvqGQAAAASSURBVBhXY5BzWP8fGTOQLgAAQXAgwTiZ7gkAAAAASUVORK5CYII="

function Invoke-PsqlBytes {
    param(
        [Parameter(Mandatory = $true)][byte[]]$SqlBytes,
        [string]$ExtraArgs = "",
        [switch]$QuietOutput
    )

    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = "docker"
    $psi.Arguments = "compose -f `"$composeFile`" exec -T -e PGCLIENTENCODING=UTF8 $ComposeService psql -v ON_ERROR_STOP=1 -U $DbUser -d $DbName $ExtraArgs"
    $psi.WorkingDirectory = $beRoot
    $psi.UseShellExecute = $false
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.StandardOutputEncoding = [System.Text.UTF8Encoding]::new($false)
    $psi.StandardErrorEncoding = [System.Text.UTF8Encoding]::new($false)

    $proc = [System.Diagnostics.Process]::Start($psi)
    try {
        $proc.StandardInput.BaseStream.Write($SqlBytes, 0, $SqlBytes.Length)
        $proc.StandardInput.BaseStream.Flush()
        $proc.StandardInput.Close()

        $stdoutTask = $proc.StandardOutput.ReadToEndAsync()
        $stderrTask = $proc.StandardError.ReadToEndAsync()
        $proc.WaitForExit()

        $stdout = $stdoutTask.GetAwaiter().GetResult()
        $stderr = $stderrTask.GetAwaiter().GetResult()
    } finally {
        $exitCode = $proc.ExitCode
        $proc.Dispose()
    }

    if (-not $QuietOutput) {
        if (-not [string]::IsNullOrWhiteSpace($stdout)) { Write-Host $stdout.TrimEnd() }
        if (-not [string]::IsNullOrWhiteSpace($stderr)) { Write-Host $stderr.TrimEnd() -ForegroundColor DarkGray }
    } elseif ($exitCode -ne 0 -and -not [string]::IsNullOrWhiteSpace($stderr)) {
        Write-Host $stderr.TrimEnd() -ForegroundColor Red
    }

    if ($exitCode -ne 0) {
        throw "psql exited with code $exitCode"
    }

    return $stdout
}

function Invoke-PsqlFile {
    param([Parameter(Mandatory = $true)][string]$FilePath)
    if (-not (Test-Path -LiteralPath $FilePath)) {
        throw "SQL script not found: $FilePath"
    }
    $bytes = [System.IO.File]::ReadAllBytes($FilePath)
    [void](Invoke-PsqlBytes -SqlBytes $bytes)
}

function Invoke-PsqlQuery {
    param([Parameter(Mandatory = $true)][string]$Sql)
    $bytes = [System.Text.UTF8Encoding]::new($false).GetBytes($Sql)
    return (Invoke-PsqlBytes -SqlBytes $bytes -ExtraArgs "-t -A -F ," -QuietOutput)
}

function Assert-PostgresReady {
    Write-Host "[CHECK] Verifying PostgreSQL 17 service ($ComposeService)..." -ForegroundColor Cyan
    Push-Location $beRoot
    try {
        & docker compose -f $composeFile exec -T $ComposeService pg_isready -U $DbUser -d $DbName | Out-Null
        if ($LASTEXITCODE -ne 0) {
            throw "PostgreSQL container '$ComposeService' is not ready. Run 'docker compose up -d' in $beRoot first."
        }
    } finally {
        Pop-Location
    }
    Write-Host "[OK] PostgreSQL is ready." -ForegroundColor Green
}

function Sync-EvidenceStubFiles {
    param([switch]$CheckOnly)

    $jpegBytes = [Convert]::FromBase64String($StubJpegBase64)
    $pngBytes = [Convert]::FromBase64String($StubPngBase64)

    $rawRows = Invoke-PsqlQuery -Sql "SELECT DISTINCT storage_key, mime_type FROM attendance_evidences WHERE id::text LIKE 'a2005000-%' ORDER BY storage_key;"
    $entries = New-Object System.Collections.Generic.List[object]
    foreach ($line in ($rawRows -split "`r?`n")) {
        $trimmed = $line.Trim()
        if ([string]::IsNullOrWhiteSpace($trimmed)) { continue }
        $parts = $trimmed -split ",", 2
        if ($parts.Count -eq 2) {
            $entries.Add([PSCustomObject]@{ Key = $parts[0].Trim(); Mime = $parts[1].Trim() })
        }
    }

    if ($entries.Count -eq 0) {
        throw "No seeded attendance_evidences storage keys found in database."
    }

    if ($CheckOnly) {
        Write-Host "[VERIFY] Checking $($entries.Count) seeded evidence stub file(s) in $EvidenceDir ..." -ForegroundColor Cyan
        foreach ($e in $entries) {
            if ($e.Key -notmatch '^[a-zA-Z0-9._-]+$') {
                throw "Unsafe storage_key detected: $($e.Key)"
            }
            $filePath = Join-Path $EvidenceDir $e.Key
            if (-not (Test-Path -LiteralPath $filePath)) {
                throw "Missing stub evidence file: $filePath (run load-qa-dataset.ps1 without -VerifyOnly to provision)"
            }
            $fileBytes = [System.IO.File]::ReadAllBytes($filePath)
            if ($fileBytes.Length -le 0 -or $fileBytes.Length -ge 5242880) {
                throw "Invalid stub evidence file size ($($fileBytes.Length) bytes): $filePath"
            }
            $isJpg = ($fileBytes.Length -ge 3 -and $fileBytes[0] -eq 0xFF -and $fileBytes[1] -eq 0xD8 -and $fileBytes[2] -eq 0xFF)
            $isPng = ($fileBytes.Length -ge 8 -and $fileBytes[0] -eq 0x89 -and $fileBytes[1] -eq 0x50 -and $fileBytes[2] -eq 0x4E -and $fileBytes[3] -eq 0x47)
            if (-not ($isJpg -or $isPng)) {
                throw "Stub file failed JPEG/PNG magic-byte verification: $filePath"
            }
        }
        Write-Host "[OK] All $($entries.Count) evidence stub files exist with valid JPEG/PNG magic bytes." -ForegroundColor Green
        return
    }

    Write-Host "[EVIDENCE] Provisioning $($entries.Count) stub image file(s) into $EvidenceDir ..." -ForegroundColor Cyan
    if (-not (Test-Path -LiteralPath $EvidenceDir)) {
        New-Item -ItemType Directory -Force -Path $EvidenceDir | Out-Null
    }

    foreach ($e in $entries) {
        if ($e.Key -notmatch '^[a-zA-Z0-9._-]+$') {
            throw "Refusing to write unsafe storage_key: $($e.Key)"
        }
        $targetPath = Join-Path $EvidenceDir $e.Key
        $bytesToWrite = if ($e.Mime -eq "image/png" -or $e.Key.EndsWith(".png")) { $pngBytes } else { $jpegBytes }
        [System.IO.File]::WriteAllBytes($targetPath, $bytesToWrite)
    }
    Write-Host "[OK] Provisioned $($entries.Count) stub evidence file(s) in $EvidenceDir." -ForegroundColor Green
}

function Sync-JMeterStudentsCsv {
    param([switch]$CheckOnly)

    if ($CheckOnly) {
        if (-not (Test-Path -LiteralPath $jmeterCsvPath)) {
            throw "Missing JMeter perf_students.csv at $jmeterCsvPath"
        }
        $lineCount = (Get-Content -LiteralPath $jmeterCsvPath -Encoding UTF8).Count
        $dataRows = $lineCount - 1
        if ($dataRows -lt 3000) {
            throw "JMeter perf_students.csv has only $dataRows rows (expected >= 3000): $jmeterCsvPath"
        }
        Write-Host "[OK] JMeter perf_students.csv verified ($dataRows student rows)." -ForegroundColor Green
        return
    }

    Write-Host "[JMETER] Exporting 3,000 active QA students to $jmeterCsvPath ..." -ForegroundColor Cyan
    $rawRows = Invoke-PsqlQuery -Sql "SELECT u.login_id, u.class_id FROM app_user u WHERE u.id::text LIKE 'a2000600-%' AND u.status = 'ACTIVE' ORDER BY u.login_id ASC;"
    $outLines = New-Object System.Collections.Generic.List[string]
    $outLines.Add("loginId,password,classId")

    foreach ($line in ($rawRows -split "`r?`n")) {
        $trimmed = $line.Trim()
        if ([string]::IsNullOrWhiteSpace($trimmed)) { continue }
        $parts = $trimmed -split ",", 2
        if ($parts.Count -eq 2) {
            $outLines.Add("$($parts[0].Trim()),$DemoPassword,$($parts[1].Trim())")
        }
    }

    $studentCount = $outLines.Count - 1
    if ($studentCount -lt 3000) {
        throw "Expected >= 3000 active QA students for perf_students.csv, got $studentCount."
    }

    $csvDir = Split-Path -Parent $jmeterCsvPath
    if (-not (Test-Path -LiteralPath $csvDir)) {
        New-Item -ItemType Directory -Force -Path $csvDir | Out-Null
    }
    [System.IO.File]::WriteAllLines($jmeterCsvPath, $outLines, [System.Text.UTF8Encoding]::new($false))
    Write-Host "[OK] Wrote $studentCount student rows to $jmeterCsvPath." -ForegroundColor Green
}

# =============================================================================
# Main Execution Flow
# =============================================================================
$sw = [System.Diagnostics.Stopwatch]::StartNew()

Assert-PostgresReady

if ($ResetOnly) {
    Write-Host "[RESET] Executing scripts/reset-qa-dataset.sql ..." -ForegroundColor Yellow
    Invoke-PsqlFile -FilePath $resetSql
    $sw.Stop()
    Write-Host "[DONE] QA dataset reset completed in $([Math]::Round($sw.Elapsed.TotalSeconds, 2))s." -ForegroundColor Green
    exit 0
}

if ($VerifyOnly) {
    Write-Host "[VERIFY] Executing scripts/verify-qa-dataset.sql ..." -ForegroundColor Cyan
    Invoke-PsqlFile -FilePath $verifySql
    Sync-EvidenceStubFiles -CheckOnly
    if ($GenerateJMeterCsv) {
        Sync-JMeterStudentsCsv -CheckOnly
    }
    $sw.Stop()
    Write-Host "[DONE] QA dataset verification PASSED in $([Math]::Round($sw.Elapsed.TotalSeconds, 2))s." -ForegroundColor Green
    exit 0
}

if ($Reset) {
    Write-Host "[RESET] Resetting existing QA dataset before reload..." -ForegroundColor Yellow
    Invoke-PsqlFile -FilePath $resetSql
}

Write-Host "[SEED] Applying scripts/seed-qa-dataset.sql ..." -ForegroundColor Cyan
Invoke-PsqlFile -FilePath $seedSql

Write-Host "[VERIFY] Running scripts/verify-qa-dataset.sql ..." -ForegroundColor Cyan
Invoke-PsqlFile -FilePath $verifySql

Sync-EvidenceStubFiles

if ($GenerateJMeterCsv) {
    Sync-JMeterStudentsCsv
}

$sw.Stop()
Write-Host "[DONE] QA seed dataset loaded, verified, and aligned in $([Math]::Round($sw.Elapsed.TotalSeconds, 2))s." -ForegroundColor Green
