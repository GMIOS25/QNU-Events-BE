<#
.SYNOPSIS
    Chạy bộ kiểm thử hiệu năng Apache JMeter 5.6.3 (01..07 & 03-full) cho QNU-Events Backend và đánh giá SLA từng API (SRS v1.2 §4.1 / QE-85 / QE-46).

.DESCRIPTION
    - Hỗ trợ đầy đủ kịch bản:
        01      : Baseline Read & Auth Load
        02      : Registration Quota Burst & Waitlist FIFO (QE-39)
        03      : P1 Concentrated Check-in Smoke/Scaled (QR/GPS via -P1Mode qr|gps)
        03-full : P1 Full-Scale 3.000 SV / 60s (40 -> 100 req/s x 10s -> 40 req/s) + 100 Read Sessions + 300 Live Replays + DB Verify (QE-46)
        04      : Stress & Spike Resilience (100 req/s read wave)
        05      : P2 Concurrent 2 MiB Evidence Upload (NFR-PERF-004, cô lập khỏi P1)
        06      : P3-Import 3.000-Row Student Import CSV & XLSX (NFR-PERF-005, cô lập)
        07      : P3-Export 3.000-Row Attendance Export CSV & XLSX (NFR-PERF-005 / QE-63, cô lập)
        all     : Chạy tuần tự 01 -> 06 (tương thích ngược Sprint 2 QE-85)
    - Không dùng DurationAssertion từng mẫu; giữ nguyên 100% mẫu chậm/timeout để tính min/avg/p50/p90/p95/p99/max trung thực (R1, R2).
    - Tách bạch Lỗi kỹ thuật (5xx/429/timeout/network/assertion) khỏi Từ chối nghiệp vụ (4xx).
    - Tùy chọn -CollectTelemetry thu thập CPU/RAM Host, JVM BE, Docker PostgreSQL 17 và kết nối pg_stat_activity ra CSV/JSON.
    - Tự động xóa sạch tệp JWT tạm (p1_tokens*.csv, p1_checkin_schedule.csv, p1_read_tokens.csv) sau khi chạy (R7).

.EXAMPLE
    # Chạy smoke nhanh 01..06 (Sprint 2 QE-85)
    .\run-jmeter.ps1 -Plan all -SmokeMode -CleanupAfterRun

    # Chạy P1 toàn tải 3.000 SV (QR rồi tái sử dụng token cho GPS)
    .\run-jmeter.ps1 -Plan 03-full -P1Mode qr -P1CheckInUsers 3000 -P1ReadUsers 100 -P1Workers 150 -KeepP1Tokens -CollectTelemetry
    .\run-jmeter.ps1 -Plan 03-full -P1Mode gps -P1CheckInUsers 3000 -P1ReadUsers 100 -P1Workers 150 -CollectTelemetry -CleanupAfterRun

    # Chạy P2 chuẩn 20 x 2 MiB đồng thời
    .\run-jmeter.ps1 -Plan 05 -P2Users 20 -CollectTelemetry -CleanupAfterRun

    # Chạy P3-Import & P3-Export chuẩn 3.000 dòng
    .\run-jmeter.ps1 -Plan 06 -P3RowCount 3000 -CollectTelemetry
    .\run-jmeter.ps1 -Plan 07 -P3ExportExpectedRows 3000 -P3ExportLoops 3 -CollectTelemetry
#>
param(
    [ValidateSet("01", "02", "03", "03-full", "04", "05", "06", "07", "all")]
    [string]$Plan = "01",
    [switch]$SmokeMode,
    [string]$HostName = "localhost",
    [int]$Port = 8080,
    [string]$Protocol = "http",
    [int]$Threads = 20,
    [int]$Duration = 60,
    [int]$BurstUsers = 30,
    [int]$QuotaTotal = 5,
    [int]$P1CheckInUsers = 30,
    [int]$P1ReadUsers = 20,
    [int]$P1Workers = 150,
    [int]$P1ReadDuration = 70,
    [ValidateSet("qr", "gps")]
    [string]$P1Mode = "qr",
    [int]$StressThreads = 60,
    [int]$TargetRpm = 6000,
    [int]$P2Users = 20,
    [int]$P3RowCount = 3000,
    [string]$P3ExportEventId = "a2001000-0000-4000-8000-000000000044",
    [int]$P3ExportExpectedRows = 3000,
    [int]$P3ExportLoops = 3,
    [int]$GenerateCsvCount = 0,
    [string]$JavaExe = "",
    [switch]$SkipP3Cleanup,
    [switch]$CleanupAfterRun,
    [switch]$CollectTelemetry,
    [switch]$KeepP1Tokens
)

$ErrorActionPreference = "Stop"

# Áp dụng mặc định SmokeMode nếu người dùng không ghi đè tham số riêng
if ($SmokeMode) {
    if (-not $PSBoundParameters.ContainsKey("Threads"))              { $Threads = 10 }
    if (-not $PSBoundParameters.ContainsKey("Duration"))             { $Duration = 20 }
    if (-not $PSBoundParameters.ContainsKey("BurstUsers"))           { $BurstUsers = 15 }
    if (-not $PSBoundParameters.ContainsKey("QuotaTotal"))           { $QuotaTotal = 5 }
    if (-not $PSBoundParameters.ContainsKey("P1CheckInUsers"))       { $P1CheckInUsers = 15 }
    if (-not $PSBoundParameters.ContainsKey("P1ReadUsers"))          { $P1ReadUsers = 10 }
    if (-not $PSBoundParameters.ContainsKey("StressThreads"))        { $StressThreads = 20 }
    if (-not $PSBoundParameters.ContainsKey("TargetRpm"))            { $TargetRpm = 2400 }
    if (-not $PSBoundParameters.ContainsKey("P2Users"))              { $P2Users = 5 }
    if (-not $PSBoundParameters.ContainsKey("P3RowCount"))           { $P3RowCount = 300 }
    if (-not $PSBoundParameters.ContainsKey("P3ExportLoops"))        { $P3ExportLoops = 1 }
}

$scriptDir   = Split-Path -Parent $MyInvocation.MyCommand.Path
$jmeterRoot  = Split-Path -Parent $scriptDir
$beRoot      = (Resolve-Path (Join-Path $jmeterRoot "..\..\..\..")).Path
$plansDir    = Join-Path $jmeterRoot "plans"
$dataDir     = Join-Path $jmeterRoot "data"
$configFile  = Join-Path $jmeterRoot "config\user.properties"
$outRoot     = Join-Path $beRoot "target\jmeter"
$fixturesDir = Join-Path $outRoot "fixtures"
$resultsDir  = Join-Path $outRoot "results"

New-Item -ItemType Directory -Force -Path $fixturesDir | Out-Null
New-Item -ItemType Directory -Force -Path $resultsDir | Out-Null

if ($GenerateCsvCount -gt 0) {
    $csvPath = Join-Path $dataDir "perf_students.csv"
    Write-Host "[DATA] Đang tạo $csvPath với $GenerateCsvCount tài khoản perf_sv_0001..perf_sv_$($GenerateCsvCount.ToString('0000'))..." -ForegroundColor Cyan
    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add("loginId,password,classId")
    for ($i = 1; $i -le $GenerateCsvCount; $i++) {
        $lines.Add(("perf_sv_{0:D4},Demo@12345,00000000-0000-0000-0000-000000000001" -f $i))
    }
    [System.IO.File]::WriteAllLines($csvPath, $lines, [System.Text.UTF8Encoding]::new($false))
    Write-Host "[DATA] Hoàn tất! Nhớ chạy prepare-perf-data.sql trên PostgreSQL với -v student_count=$GenerateCsvCount." -ForegroundColor Green
}

# Health check Backend trước khi bắn tải
$healthUrl = "${Protocol}://${HostName}:${Port}/actuator/health"
Write-Host "[CHECK] Kiểm tra Backend tại $healthUrl ..." -ForegroundColor Cyan
try {
    $health = Invoke-RestMethod -Uri $healthUrl -TimeoutSec 5
    Write-Host "[OK] Backend UP (status=$($health.status))" -ForegroundColor Green
} catch {
    Write-Error "Không thể kết nối Backend tại $healthUrl. Hãy khởi động PostgreSQL và chạy Backend profile 'dev' trước."
    exit 1
}

$planMap = [ordered]@{
    "01"      = "01-baseline-read-and-auth-load.jmx"
    "02"      = "02-registration-quota-burst.jmx"
    "03"      = "03-p1-dynamic-qr-checkin-load.jmx"
    "03-full" = "03b-p1-full-3000-checkin-load.jmx"
    "04"      = "04-stress-and-spike-test.jmx"
    "05"      = "05-p2-evidence-upload-load.jmx"
    "06"      = "06-p3-student-import-load.jmx"
    "07"      = "07-p3-attendance-export-load.jmx"
}

$selectedCodes = if ($Plan -eq "all") { @("01", "02", "03", "04", "05", "06") } else { @($Plan) }

# Tự động sinh fixture P2 & P3 nếu chạy Plan 05 hoặc 06
if (($selectedCodes -contains "05") -or ($selectedCodes -contains "06")) {
    $genScript = Join-Path $scriptDir "generate-p2-p3-fixtures.ps1"
    Write-Host "[FIXTURE] Chuẩn bị dữ liệu fixture P2 (2 MiB JPEG) & P3 ($P3RowCount dòng CSV/XLSX)..." -ForegroundColor Cyan
    & $genScript -OutputDir $fixturesDir -P3RowCount $P3RowCount
}

$p2ImagePath = Join-Path $fixturesDir "p2-evidence-2mb.jpg"
$p3CsvPath   = Join-Path $fixturesDir ("p3-students-{0}.csv" -f $P3RowCount)
$p3XlsxPath  = Join-Path $fixturesDir ("p3-students-{0}.xlsx" -f $P3RowCount)
$p3ExpectedValid  = $P3RowCount - 10
$p3ExpectedErrors = 10

# Gọi tiến trình ngoài an toàn trên Windows PowerShell 5.1 (tránh bị JDK 25/Log4j cảnh báo stderr ngắt script khi ErrorActionPreference=Stop)
function Invoke-NativeCommand([string]$FilePath, [string[]]$Arguments, [string]$StdInText = $null) {
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        if ($null -ne $StdInText) {
            $StdInText | & $FilePath @Arguments 2>&1 | ForEach-Object { Write-Host $_ }
        } else {
            & $FilePath @Arguments 2>&1 | ForEach-Object { Write-Host $_ }
        }
        return $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prevEap
    }
}

# Xóa sạch toàn bộ tệp JWT tạm của P1 (R7)
function Remove-P1TokenFiles {
    $patterns = @("p1_tokens*.csv", "p1_checkin_schedule.csv", "p1_read_tokens.csv", "p1_prepared_*.json")
    $deleted = 0
    foreach ($pat in $patterns) {
        Get-ChildItem -Path $fixturesDir -Filter $pat -ErrorAction SilentlyContinue | ForEach-Object {
            Remove-Item -LiteralPath $_.FullName -Force -ErrorAction SilentlyContinue
            $deleted++
        }
    }
    if ($deleted -gt 0) {
        Write-Host "[SECURITY-R7] Đã xóa $deleted tệp token/lịch tạm P1 trong $fixturesDir." -ForegroundColor Green
    }
}

# Thu thập telemetry CPU/RAM Host, JVM BE, Docker PostgreSQL 17 & pg_stat_activity trong nền
function Start-TelemetryCollector([string]$CsvPath) {
    $beProc = Get-CimInstance Win32_Process -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -eq "java.exe" -and $_.CommandLine -like "*qnu-events*" } |
        Select-Object -First 1
    $bePid = if ($beProc) { [int]$beProc.ProcessId } else { 0 }

    $pgContainerId = ""
    Push-Location $beRoot
    try {
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $cidLines = @(& docker compose ps -q postgres 2>$null)
            if ($cidLines.Count -gt 0 -and $cidLines[0]) { $pgContainerId = ([string]$cidLines[0]).Trim() }
        } finally {
            $ErrorActionPreference = $prevEap
        }
    } finally {
        Pop-Location
    }

    "timestamp,hostCpuPct,beJavaWorkingSetMb,pgCpuPct,pgMemUsageMb,pgActiveConns,pgIdleConns,pgTotalConns" |
        Set-Content -Path $CsvPath -Encoding UTF8

    $job = Start-Job -ArgumentList $CsvPath, $beRoot, $bePid, $pgContainerId -ScriptBlock {
        param($OutCsv, $RepoRoot, $TargetJavaPid, $PgCid)
        Set-Location $RepoRoot
        while ($true) {
            $ts = (Get-Date).ToString("o")
            $hostCpu = ""
            try {
                $ctr = Get-Counter '\Processor(_Total)\% Processor Time' -ErrorAction Stop
                $hostCpu = [Math]::Round($ctr.CounterSamples[0].CookedValue, 1)
            } catch {}

            $beRamMb = ""
            if ($TargetJavaPid -gt 0) {
                try {
                    $p = Get-Process -Id $TargetJavaPid -ErrorAction Stop
                    $beRamMb = [Math]::Round($p.WorkingSet64 / 1MB, 1)
                } catch {}
            }

            $pgCpu = ""
            $pgMemMb = ""
            if (-not [string]::IsNullOrWhiteSpace($PgCid)) {
                try {
                    $statLine = (& docker stats --no-stream --format "{{.CPUPerc}}|{{.MemUsage}}" $PgCid 2>$null | Select-Object -First 1)
                    if ($statLine -and $statLine -match '^([\d.]+)%\|([\d.]+)\s*([KMG]i?B)') {
                        $pgCpu = $Matches[1]
                        $memVal = [double]$Matches[2]
                        $memUnit = $Matches[3]
                        $pgMemMb = switch -Regex ($memUnit) {
                            '^G' { [Math]::Round($memVal * 1024.0, 1) }
                            '^K' { [Math]::Round($memVal / 1024.0, 1) }
                            default { [Math]::Round($memVal, 1) }
                        }
                    }
                } catch {}
            }

            $pgAct = ""
            $pgIdle = ""
            $pgTot = ""
            try {
                $sql = "SELECT count(*) FILTER (WHERE state='active'), count(*) FILTER (WHERE state='idle'), count(*) FROM pg_stat_activity WHERE datname='qnu_events';"
                $actLine = (& docker compose exec -T postgres psql -U qnu_events -d qnu_events -t -A -F "," -c $sql 2>$null | Select-Object -First 1)
                if ($actLine -and $actLine -match '^\d+,\d+,\d+$') {
                    $parts = $actLine.Split(",")
                    $pgAct = $parts[0]
                    $pgIdle = $parts[1]
                    $pgTot = $parts[2]
                }
            } catch {}

            "$ts,$hostCpu,$beRamMb,$pgCpu,$pgMemMb,$pgAct,$pgIdle,$pgTot" |
                Add-Content -Path $OutCsv -Encoding UTF8
            Start-Sleep -Seconds 1
        }
    }
    return $job
}

function Stop-TelemetryCollector($Job, [string]$CsvPath, [string]$SummaryJsonPath) {
    if ($null -eq $Job) { return }
    try {
        Stop-Job -Job $Job -ErrorAction SilentlyContinue
        Remove-Job -Job $Job -Force -ErrorAction SilentlyContinue
    } catch {}

    if (-not (Test-Path -LiteralPath $CsvPath)) { return }
    $rows = @(Import-Csv -LiteralPath $CsvPath)
    if ($rows.Count -eq 0) { return }

    function Get-ColStats($Items, [string]$Col) {
        $vals = @($Items | ForEach-Object {
            $raw = [string]$_.$Col
            $v = 0.0
            if ([double]::TryParse($raw, [System.Globalization.NumberStyles]::Any, [System.Globalization.CultureInfo]::InvariantCulture, [ref]$v)) { $v }
        })
        if ($vals.Count -eq 0) { return @{ avg = $null; peak = $null; count = 0 } }
        return @{
            avg   = [Math]::Round(($vals | Measure-Object -Average).Average, 1)
            peak  = [Math]::Round(($vals | Measure-Object -Maximum).Maximum, 1)
            count = $vals.Count
        }
    }

    $summary = [ordered]@{
        samples            = $rows.Count
        csvPath            = $CsvPath
        hostCpuPct         = (Get-ColStats $rows "hostCpuPct")
        beJavaWorkingSetMb = (Get-ColStats $rows "beJavaWorkingSetMb")
        pgCpuPct           = (Get-ColStats $rows "pgCpuPct")
        pgMemUsageMb       = (Get-ColStats $rows "pgMemUsageMb")
        pgActiveConns      = (Get-ColStats $rows "pgActiveConns")
        pgIdleConns        = (Get-ColStats $rows "pgIdleConns")
        pgTotalConns       = (Get-ColStats $rows "pgTotalConns")
    }
    ($summary | ConvertTo-Json -Depth 4) | Set-Content -Path $SummaryJsonPath -Encoding UTF8

    Write-Host ("[TELEMETRY] {0} mẫu | HostCPU avg={1}% peak={2}% | BE_RAM peak={3}MB | PG_CPU peak={4}% | PG_RAM peak={5}MB | PG_Active peak={6} / Total peak={7}" -f `
        $summary.samples, $summary.hostCpuPct.avg, $summary.hostCpuPct.peak, `
        $summary.beJavaWorkingSetMb.peak, $summary.pgCpuPct.peak, $summary.pgMemUsageMb.peak, `
        $summary.pgActiveConns.peak, $summary.pgTotalConns.peak) -ForegroundColor DarkCyan
}

# Tìm bộ thực thi JMeter 5.6.3: ưu tiên CLI `jmeter` trên PATH, nếu không thì dùng Maven jmeter:configure (không dùng -DskipTests!)
function Resolve-JMeterRunner {
    $cli = Get-Command jmeter -ErrorAction SilentlyContinue
    if ($cli) {
        return @{ Mode = "cli"; Path = $cli.Source; Home = "" }
    }
    $targetDir = Join-Path $beRoot "target"
    $bundledJar = Get-ChildItem -Path $targetDir -Filter "ApacheJMeter*.jar" -Recurse -ErrorAction SilentlyContinue |
        Where-Object { $_.Directory.Name -eq "bin" -and $_.Name -match '^ApacheJMeter(-[\d.]+)?\.jar$' } |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $bundledJar) {
        Write-Host "[SETUP] Không thấy 'jmeter' trên PATH -> Chạy Maven jmeter:configure -Pjmeter-test để giải nén Apache JMeter 5.6.3..." -ForegroundColor Yellow
        Push-Location $beRoot
        try {
            $mvnExit = Invoke-NativeCommand ".\mvnw.cmd" @("-B", "-ntp", "jmeter:configure", "-Pjmeter-test")
            if ($mvnExit -ne 0) {
                throw "Maven jmeter:configure thất bại (exit=$mvnExit)."
            }
        } finally {
            Pop-Location
        }
        $bundledJar = Get-ChildItem -Path $targetDir -Filter "ApacheJMeter*.jar" -Recurse -ErrorAction SilentlyContinue |
            Where-Object { $_.Directory.Name -eq "bin" -and $_.Name -match '^ApacheJMeter(-[\d.]+)?\.jar$' } |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
    }
    if (-not $bundledJar) {
        throw "Không tìm thấy ApacheJMeter*.jar dưới $targetDir sau khi chạy jmeter:configure."
    }
    $jmeterHome = Split-Path -Parent (Split-Path -Parent $bundledJar.FullName)
    return @{ Mode = "jar"; Path = $bundledJar.FullName; Home = $jmeterHome }
}

function Get-Percentile([double[]]$SortedValues, [double]$Percentile) {
    if (-not $SortedValues -or $SortedValues.Count -eq 0) { return 0.0 }
    $idx = [Math]::Min($SortedValues.Count - 1, [Math]::Max(0, [int][Math]::Ceiling($Percentile * $SortedValues.Count) - 1))
    return [Math]::Round($SortedValues[$idx], 1)
}

function Test-IsTechnicalError($Row) {
    $code = ([string]$Row.responseCode).Trim()
    $ok   = ([string]$Row.success).Trim().ToLowerInvariant() -eq "true"
    $numCode = 0
    $isNumeric = [int]::TryParse($code, [ref]$numCode)

    if (-not $isNumeric) { return $true }
    if ($numCode -ge 500 -or $numCode -eq 429) { return $true }
    if ($numCode -ge 400 -and $numCode -lt 500) { return $false }
    return (-not $ok)
}

function Test-IsBusiness4xx($Row) {
    $code = ([string]$Row.responseCode).Trim()
    $numCode = 0
    if ([int]::TryParse($code, [ref]$numCode)) {
        return ($numCode -ge 400 -and $numCode -lt 500 -and $numCode -ne 429)
    }
    return $false
}

function Compute-P1WaveMetrics($AllRows) {
    $checkInRows = @($AllRows | Where-Object { $_.label -like "P1-03*" })
    if ($checkInRows.Count -eq 0) { return $null }

    $starts = [long[]]($checkInRows | ForEach-Object { [long]$_.timeStamp } | Sort-Object)
    $minTs = $starts[0]
    $maxEnd = ($checkInRows | ForEach-Object { [long]$_.timeStamp + [long]$_.elapsed } | Measure-Object -Maximum).Maximum
    $wallSec = [Math]::Max(1.0, ($maxEnd - $minTs) / 1000.0)

    # Sliding 10s & 1s window peak RPS
    $maxIn10s = 0
    $left = 0
    for ($right = 0; $right -lt $starts.Count; $right++) {
        while (($starts[$right] - $starts[$left]) -ge 10000) { $left++ }
        $win = $right - $left + 1
        if ($win -gt $maxIn10s) { $maxIn10s = $win }
    }

    $maxIn1s = 0
    $left = 0
    for ($right = 0; $right -lt $starts.Count; $right++) {
        while (($starts[$right] - $starts[$left]) -ge 1000) { $left++ }
        $win = $right - $left + 1
        if ($win -gt $maxIn1s) { $maxIn1s = $win }
    }

    $w1Count = ($starts | Where-Object { ($_ - $minTs) -lt 25000 }).Count
    $w2Count = ($starts | Where-Object { ($_ - $minTs) -ge 25000 -and ($_ - $minTs) -lt 35000 }).Count
    $w3Count = ($starts | Where-Object { ($_ - $minTs) -ge 35000 }).Count
    $w3Span  = [Math]::Max(1.0, (($starts[$starts.Count - 1] - $minTs) - 35000.0) / 1000.0)

    return [ordered]@{
        checkInSamples      = $checkInRows.Count
        totalCheckInWallSec = [Math]::Round($wallSec, 2)
        avgCheckInRps       = [Math]::Round($checkInRows.Count / $wallSec, 2)
        peak1sRps           = $maxIn1s
        peak10sWindowCount  = $maxIn10s
        peak10sWindowRps    = [Math]::Round($maxIn10s / 10.0, 2)
        wave1Count_0_25s    = $w1Count
        wave1Rps_0_25s      = [Math]::Round($w1Count / 25.0, 2)
        wave2Count_25_35s   = $w2Count
        wave2Rps_25_35s     = [Math]::Round($w2Count / 10.0, 2)
        wave3Count_35sPlus  = $w3Count
        wave3SpanSec        = [Math]::Round($w3Span, 2)
        wave3Rps_35sPlus    = [Math]::Round($w3Count / $w3Span, 2)
    }
}

function Invoke-P1FullDbVerify([string]$EventId, [string]$OutJsonPath) {
    Write-Host "[DB-VERIFY] Đối chiếu trực tiếp PostgreSQL cho sự kiện P1 $EventId ..." -ForegroundColor Cyan
    $sql = "SELECT e.registered_count, e.quota_total, (SELECT COUNT(*) FROM attendances a WHERE a.event_id = e.id AND a.status = 'ACCEPTED') AS accepted_rows, (SELECT COUNT(DISTINCT a.student_id) FROM attendances a WHERE a.event_id = e.id AND a.status = 'ACCEPTED') AS accepted_distinct, (SELECT COUNT(*) FROM (SELECT student_id FROM attendances WHERE event_id = e.id AND status = 'ACCEPTED' GROUP BY student_id HAVING COUNT(*) > 1) d) AS dup_accepted, (SELECT COUNT(*) FROM attendance_attempts t WHERE t.event_id = e.id) AS attempt_rows, (SELECT COUNT(*) FROM attendance_attempts t WHERE t.event_id = e.id AND t.outcome = 'ACCEPTED') AS attempt_accepted FROM events e WHERE e.id = '$EventId';"
    Push-Location $beRoot
    try {
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $rawLines = @(& docker compose exec -T postgres psql -U qnu_events -d qnu_events -t -A -F "," -c $sql 2>$null)
            $exit = $LASTEXITCODE
            $raw = if ($rawLines.Count -gt 0) { [string]$rawLines[0] } else { "" }
        } finally {
            $ErrorActionPreference = $prevEap
        }
        if ($exit -ne 0 -or [string]::IsNullOrWhiteSpace($raw)) {
            Write-Warning "Không thể chạy DB verify cho sự kiện $EventId (exit=$exit)."
            return $null
        }
        $p = $raw.Trim().Split(",")
        $obj = [ordered]@{
            eventId             = $EventId
            registeredCount     = [int]$p[0]
            quotaTotal          = [int]$p[1]
            acceptedRows        = [int]$p[2]
            acceptedDistinct    = [int]$p[3]
            duplicateAccepted   = [int]$p[4]
            attemptRows         = [int]$p[5]
            attemptAcceptedRows = [int]$p[6]
            overbooking         = ([int]$p[0] -gt [int]$p[1])
            verifiedAt          = (Get-Date).ToString("o")
        }
        ($obj | ConvertTo-Json -Depth 4) | Set-Content -Path $OutJsonPath -Encoding UTF8
        $color = if ($obj.duplicateAccepted -eq 0 -and -not $obj.overbooking) { "Green" } else { "Red" }
        Write-Host ("[DB-VERIFY] reg={0}/{1} | accepted={2} (distinct={3}, dup={4}) | attempts={5} (accepted={6}) | overbooking={7}" -f `
            $obj.registeredCount, $obj.quotaTotal, $obj.acceptedRows, $obj.acceptedDistinct, $obj.duplicateAccepted, `
            $obj.attemptRows, $obj.attemptAcceptedRows, $obj.overbooking) -ForegroundColor $color
        return $obj
    } finally {
        Pop-Location
    }
}

function Evaluate-SlaReport([string]$PlanCode, [string]$CsvResultPath, [string]$JsonSummaryPath) {
    if (-not (Test-Path $CsvResultPath)) {
        Write-Host "[FAIL] Không tìm thấy tệp kết quả CSV: $CsvResultPath" -ForegroundColor Red
        return $false
    }
    $rows = @(Import-Csv $CsvResultPath)
    if ($rows.Count -eq 0) {
        Write-Host "[FAIL] Tệp kết quả CSV rỗng: $CsvResultPath" -ForegroundColor Red
        return $false
    }

    $planPassed = $true
    $violations = New-Object System.Collections.Generic.List[string]
    $apiSummaries = New-Object System.Collections.Generic.List[object]

    $groups = $rows | Group-Object -Property label | Sort-Object Name

    Write-Host ("`n================ ĐÁNH GIÁ SLA THEO TỪNG API — PLAN {0} (SRS v1.2 §4.1) ================" -f $PlanCode) -ForegroundColor Yellow
    Write-Host ("{0,-50} {1,5} {2,6} {3,6} {4,6} {5,6} {6,6} {7,6} {8,6} {9,6} {10,5} {11}" -f "API Label", "N", "RPS", "Min", "Avg", "p50", "p95", "p99", "Max", "Tech%", "B4xx", "Gate") -ForegroundColor Cyan
    Write-Host ("-" * 124)

    foreach ($g in $groups) {
        $label = $g.Name
        $items = @($g.Group)
        $n = $items.Count
        $isControl = $label.StartsWith("[Setup]") -or $label.StartsWith("[Verify]")

        $times = [double[]]($items | ForEach-Object { [double]$_.elapsed } | Sort-Object)
        $minMs = [Math]::Round($times[0], 1)
        $maxMs = [Math]::Round($times[$times.Count - 1], 1)
        $avg   = [Math]::Round(($times | Measure-Object -Average).Average, 1)
        $p50   = Get-Percentile $times 0.50
        $p90   = Get-Percentile $times 0.90
        $p95   = Get-Percentile $times 0.95
        $p99   = Get-Percentile $times 0.99

        $minTs = ($items | ForEach-Object { [long]$_.timeStamp } | Measure-Object -Minimum).Minimum
        $maxTs = ($items | ForEach-Object { [long]$_.timeStamp + [long]$_.elapsed } | Measure-Object -Maximum).Maximum
        $sec = [Math]::Max(1.0, ($maxTs - $minTs) / 1000.0)
        $rps = [Math]::Round($n / $sec, 2)

        $techErrCount = ($items | Where-Object { Test-IsTechnicalError $_ }).Count
        $biz4xxCount  = ($items | Where-Object { Test-IsBusiness4xx $_ }).Count
        $assertFails  = ($items | Where-Object { ([string]$_.success).ToLowerInvariant() -ne "true" }).Count
        $techErrPct   = [Math]::Round(($techErrCount * 100.0) / $n, 2)

        # Tính riêng thời gian mạng/truyền vs server TTFB (bắt buộc cho P2 NFR-PERF-004)
        $avgLatency = [Math]::Round((($items | ForEach-Object { [double]$_.Latency }) | Measure-Object -Average).Average, 1)
        $avgConnect = [Math]::Round((($items | ForEach-Object { [double]$_.Connect }) | Measure-Object -Average).Average, 1)
        $avgTransfer = [Math]::Round([Math]::Max(0.0, $avg - $avgLatency), 1)

        $apiPass = $true
        $reason = "PASS"

        if ($isControl) {
            if ($assertFails -gt 0) {
                $apiPass = $false
                $reason = "FAIL(control:$assertFails)"
                $violations.Add("$label failed ($assertFails/$n assertions)")
            } else {
                $reason = "CTRL-OK"
            }
        } elseif ($PlanCode -eq "05" -and $label -like "P2-03*") {
            # P2 Evidence Upload: >= 95% PENDING <= 15.000ms, 0 5xx
            $p2OkWithinSla = ($items | Where-Object {
                ([string]$_.success).ToLowerInvariant() -eq "true" -and ([double]$_.elapsed) -le 15000.0
            }).Count
            $p2PassPct = [Math]::Round(($p2OkWithinSla * 100.0) / $n, 2)
            $p2FiveXx = ($items | Where-Object { ([string]$_.responseCode) -match '^5\d\d$' }).Count
            if ($p2FiveXx -gt 0 -or $p2PassPct -lt 95.0 -or $p95 -gt 15000.0) {
                $apiPass = $false
                $reason = "FAIL(P2)"
                $violations.Add("$label P2 SLA breach: pass<=15s=$p2PassPct% (<95%), p95=${p95}ms, 5xx=$p2FiveXx")
            }
        } elseif ($PlanCode -eq "06" -and $label -like "P3-*") {
            # P3-Import: <= 60.000ms, 0 lỗi kỹ thuật / assertion fail
            if ($assertFails -gt 0 -or $techErrCount -gt 0 -or $maxMs -gt 60000.0) {
                $apiPass = $false
                $reason = "FAIL(P3-IMP)"
                $violations.Add("$label P3-Import SLA breach: max=${maxMs}ms (>60000ms) or techErr=$techErrCount or fails=$assertFails")
            }
        } elseif ($PlanCode -eq "07" -and $label -like "P3-Export*") {
            # P3-Export (QE-63): <= 30.000ms, 0 lỗi kỹ thuật / assertion fail
            if ($assertFails -gt 0 -or $techErrCount -gt 0 -or $maxMs -gt 30000.0) {
                $apiPass = $false
                $reason = "FAIL(P3-EXP)"
                $violations.Add("$label P3-Export SLA breach: max=${maxMs}ms (>30000ms) or techErr=$techErrCount or fails=$assertFails")
            }
        } else {
            # Interactive APIs (P1 / Baseline / Burst / Stress): TechErr% <= 1.0%, p95 <= 2000ms, p99 <= 5000ms
            if ($techErrPct -gt 1.0 -or $p95 -gt 2000.0 -or $p99 -gt 5000.0 -or $assertFails -gt 0) {
                $apiPass = $false
                $reason = "FAIL(P1)"
                $violations.Add("$label SLA breach: techErr=$techErrPct% ($techErrCount/$n), p95=${p95}ms, p99=${p99}ms, fails=$assertFails")
            }
        }

        if (-not $apiPass) { $planPassed = $false }

        $shortLabel = if ($label.Length -gt 49) { $label.Substring(0, 46) + "..." } else { $label }
        $color = if ($apiPass) { "Green" } else { "Red" }
        Write-Host ("{0,-50} {1,5} {2,6} {3,6} {4,6} {5,6} {6,6} {7,6} {8,6} {9,5}% {10,5} {11}" -f `
            $shortLabel, $n, $rps, $minMs, $avg, $p50, $p95, $p99, $maxMs, $techErrPct, $biz4xxCount, $reason) -ForegroundColor $color

        if ($PlanCode -eq "05" -and $label -like "P2-03*") {
            Write-Host ("   -> [P2 Breakdown] Avg Total={0}ms | Server TTFB/Latency={1}ms | Connect={2}ms | Read/Transfer Delta={3}ms" -f $avg, $avgLatency, $avgConnect, $avgTransfer) -ForegroundColor DarkCyan
        }

        $apiSummaries.Add([pscustomobject]@{
            label              = $label
            samples            = $n
            durationSec        = [Math]::Round($sec, 2)
            rps                = $rps
            minMs              = $minMs
            avgMs              = $avg
            p50Ms              = $p50
            p90Ms              = $p90
            p95Ms              = $p95
            p99Ms              = $p99
            maxMs              = $maxMs
            avgServerLatencyMs = $avgLatency
            avgConnectMs       = $avgConnect
            avgTransferDeltaMs = $avgTransfer
            technicalErrors    = $techErrCount
            technicalErrorPct  = $techErrPct
            business4xx        = $biz4xxCount
            assertionFailures  = $assertFails
            passed             = $apiPass
            verdict            = $reason
        })
    }

    $waveMetrics = $null
    if ($PlanCode -eq "03-full") {
        $waveMetrics = Compute-P1WaveMetrics -AllRows $rows
        if ($null -ne $waveMetrics) {
            Write-Host ("   -> [P1 Wave] N={0} trong {1}s | Avg={2} req/s | Peak1s={3} req/s | Peak10s={4} req/s ({5}/10s) | W1(0-25s)={6} rps | W2(25-35s)={7} rps | W3(35s+)={8} rps" -f `
                $waveMetrics.checkInSamples, $waveMetrics.totalCheckInWallSec, $waveMetrics.avgCheckInRps, `
                $waveMetrics.peak1sRps, $waveMetrics.peak10sWindowRps, $waveMetrics.peak10sWindowCount, `
                $waveMetrics.wave1Rps_0_25s, $waveMetrics.wave2Rps_25_35s, $waveMetrics.wave3Rps_35sPlus) -ForegroundColor Cyan
        }
    }

    Write-Host ("-" * 124)
    $overallColor = if ($planPassed) { "Green" } else { "Red" }
    Write-Host ("  TỔNG KẾT PLAN {0}: {1} (Tổng mẫu={2}, Vi phạm={3})" -f $PlanCode, ($(if ($planPassed) { "PASS" } else { "FAIL" })), $rows.Count, $violations.Count) -ForegroundColor $overallColor
    foreach ($v in $violations) {
        Write-Host ("   ! {0}" -f $v) -ForegroundColor Red
    }
    Write-Host "============================================================================================================================`n" -ForegroundColor Yellow

    $summaryObj = [ordered]@{
        plan          = $PlanCode
        csvResult     = $CsvResultPath
        evaluatedAt   = (Get-Date).ToString("o")
        totalSamples  = $rows.Count
        passed        = $planPassed
        violations    = @($violations.ToArray())
        p1WaveMetrics = $waveMetrics
        apis          = @($apiSummaries.ToArray())
    }
    ($summaryObj | ConvertTo-Json -Depth 6) | Set-Content -Path $JsonSummaryPath -Encoding UTF8

    return $planPassed
}

function Invoke-P3PostgresCleanup {
    Write-Host "[CLEANUP-P3] Đang dọn sinh viên tổng hợp p3_* (5999*/0599*/5998*/0598*) qua PostgreSQL (giữ nguyên audit_logs)..." -ForegroundColor Cyan
    $sql = @"
BEGIN;
DELETE FROM notifications WHERE user_id IN (SELECT id FROM app_user WHERE student_code LIKE '5999%' OR student_code LIKE '0599%' OR student_code LIKE '5998%' OR student_code LIKE '0598%' OR LOWER(COALESCE(email,'')) LIKE 'p3_%@st.qnu.edu.vn');
DELETE FROM credential_tokens WHERE user_id IN (SELECT id FROM app_user WHERE student_code LIKE '5999%' OR student_code LIKE '0599%' OR student_code LIKE '5998%' OR student_code LIKE '0598%' OR LOWER(COALESCE(email,'')) LIKE 'p3_%@st.qnu.edu.vn');
DELETE FROM student_profile WHERE user_id IN (SELECT id FROM app_user WHERE student_code LIKE '5999%' OR student_code LIKE '0599%' OR student_code LIKE '5998%' OR student_code LIKE '0598%' OR LOWER(COALESCE(email,'')) LIKE 'p3_%@st.qnu.edu.vn');
DELETE FROM auth_session WHERE user_id IN (SELECT id FROM app_user WHERE student_code LIKE '5999%' OR student_code LIKE '0599%' OR student_code LIKE '5998%' OR student_code LIKE '0598%' OR LOWER(COALESCE(email,'')) LIKE 'p3_%@st.qnu.edu.vn');
DELETE FROM user_role WHERE user_id IN (SELECT id FROM app_user WHERE student_code LIKE '5999%' OR student_code LIKE '0599%' OR student_code LIKE '5998%' OR student_code LIKE '0598%' OR LOWER(COALESCE(email,'')) LIKE 'p3_%@st.qnu.edu.vn');
DELETE FROM app_user WHERE (student_code LIKE '5999%' OR student_code LIKE '0599%' OR student_code LIKE '5998%' OR student_code LIKE '0598%' OR LOWER(COALESCE(email,'')) LIKE 'p3_%@st.qnu.edu.vn') AND id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL);
COMMIT;
"@
    Push-Location $beRoot
    try {
        $pgExit = Invoke-NativeCommand "docker" @("compose", "exec", "-T", "postgres", "psql", "-U", "qnu_events", "-d", "qnu_events", "-v", "ON_ERROR_STOP=1") $sql
        if ($pgExit -ne 0) {
            Write-Warning "Dọn dữ liệu P3 qua psql trả về exit=$pgExit."
        } else {
            Write-Host "[CLEANUP-P3] Đã dọn sạch dữ liệu sinh viên tổng hợp P3." -ForegroundColor Green
        }
    } finally {
        Pop-Location
    }
}

function Invoke-FullPerfCleanup {
    $cleanupSql = Join-Path $scriptDir "cleanup-perf-data.sql"
    $evidenceDir = if ($env:APP_STORAGE_EVIDENCE_DIR) { $env:APP_STORAGE_EVIDENCE_DIR } else { Join-Path $beRoot "data\evidence" }
    Write-Host "[CLEANUP] Đang dọn tệp ảnh minh chứng tạm [JMETER-*] và chạy cleanup-perf-data.sql qua PostgreSQL..." -ForegroundColor Cyan
    Push-Location $beRoot
    try {
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $keys = "SELECT storage_key FROM attendance_evidences WHERE event_id IN (SELECT id FROM events WHERE title LIKE '[JMETER-%');" |
                & docker compose exec -T postgres psql -U qnu_events -d qnu_events -t -A 2>$null
            $keysExit = $LASTEXITCODE
        } finally {
            $ErrorActionPreference = $prevEap
        }
        if ($keysExit -eq 0 -and $keys) {
            $removedFiles = 0
            foreach ($k in ($keys -split "`r?`n")) {
                $trimmed = $k.Trim()
                if ($trimmed -and $trimmed -match '^[a-zA-Z0-9._-]+$') {
                    $fp = Join-Path $evidenceDir $trimmed
                    if (Test-Path $fp) {
                        Remove-Item -Force $fp -ErrorAction SilentlyContinue
                        $removedFiles++
                    }
                }
            }
            if ($removedFiles -gt 0) {
                Write-Host "[CLEANUP] Đã xóa $removedFiles tệp ảnh minh chứng P2 tạm trong $evidenceDir." -ForegroundColor Green
            }
        }
        $sqlText = Get-Content -Raw -Encoding UTF8 $cleanupSql
        $cleanExit = Invoke-NativeCommand "docker" @("compose", "exec", "-T", "postgres", "psql", "-U", "qnu_events", "-d", "qnu_events", "-v", "ON_ERROR_STOP=1") $sqlText
        if ($cleanExit -ne 0) {
            Write-Warning "cleanup-perf-data.sql trả về exit=$cleanExit."
        } else {
            Write-Host "[CLEANUP] Đã dọn sạch sự kiện [JMETER-*] và tài khoản hiệu năng tạm." -ForegroundColor Green
        }
    } finally {
        Pop-Location
    }
    Remove-P1TokenFiles
}

function Get-JavaMajorVersion([string]$JavaPath) {
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $verLine = (& $JavaPath -version 2>&1 | Select-Object -First 1) -as [string]
        if ($verLine -match '"(\d+)(?:\.(\d+))?') {
            $maj = [int]$Matches[1]
            if ($maj -eq 1 -and $Matches[2]) { return [int]$Matches[2] }
            return $maj
        }
        return 0
    } catch {
        return 0
    } finally {
        $ErrorActionPreference = $prevEap
    }
}

# Apache JMeter 5.6.3 đi kèm Groovy 3.0.20 hỗ trợ tối đa Java 21 (major 65); nếu mặc định là JDK 22+ thì tự ưu tiên JDK 21/17 cài trên máy
function Resolve-JMeterJava {
    if (-not [string]::IsNullOrWhiteSpace($JavaExe)) {
        if (-not (Test-Path $JavaExe)) { throw "Không tìm thấy JavaExe: $JavaExe" }
        return $JavaExe
    }
    $defaultMajor = Get-JavaMajorVersion "java"
    if ($defaultMajor -ge 17 -and $defaultMajor -le 21) {
        return "java"
    }
    $candidates = New-Object System.Collections.Generic.List[string]
    if ($env:JAVA_HOME) {
        $jh = Join-Path $env:JAVA_HOME "bin\java.exe"
        if (Test-Path $jh) { $candidates.Add($jh) }
    }
    $roots = @(
        "C:\Program Files\Java",
        "C:\Program Files\Eclipse Adoptium",
        "C:\Program Files\Microsoft",
        "C:\Program Files\Zulu",
        "C:\Program Files\Amazon Corretto",
        (Join-Path $env:USERPROFILE ".jdks")
    )
    foreach ($r in $roots) {
        if (Test-Path $r) {
            Get-ChildItem -Path $r -Directory -ErrorAction SilentlyContinue |
                Sort-Object Name -Descending | ForEach-Object {
                    $exe = Join-Path $_.FullName "bin\java.exe"
                    if (Test-Path $exe) { $candidates.Add($exe) }
                }
        }
    }
    foreach ($cand in $candidates) {
        $maj = Get-JavaMajorVersion $cand
        if ($maj -ge 17 -and $maj -le 21) {
            Write-Host "[JAVA] Phát hiện JDK mặc định=$defaultMajor (>21, không tương thích Groovy 3.0.20 của JMeter 5.6.3) -> Dùng JDK ${maj}: $cand" -ForegroundColor Yellow
            return $cand
        }
    }
    Write-Warning "JDK mặc định=$defaultMajor (>21) và không tìm thấy JDK 17-21 cục bộ; JMeter Groovy JSR223 có thể gặp lỗi major version."
    return "java"
}

$runner = Resolve-JMeterRunner
$jmeterJava = Resolve-JMeterJava
$timestamp = Get-Date -Format "yyyyMMdd_HHmmss"
$allPassed = $true

foreach ($code in $selectedCodes) {
    $planFile  = $planMap[$code]
    $planPath  = Join-Path $plansDir $planFile
    $planBase  = [System.IO.Path]::GetFileNameWithoutExtension($planFile)
    $modeTag   = if ($code -eq "03" -or $code -eq "03-full") { "_$P1Mode" } else { "" }
    $jtlFile   = Join-Path $resultsDir "${planBase}${modeTag}_${timestamp}.csv"
    $slaJson   = Join-Path $resultsDir "${planBase}${modeTag}_${timestamp}_sla.json"
    $dbVerJson = Join-Path $resultsDir "${planBase}${modeTag}_${timestamp}_db_verify.json"
    $telCsv    = Join-Path $resultsDir "telemetry_${planBase}${modeTag}_${timestamp}.csv"
    $telJson   = Join-Path $resultsDir "telemetry_${planBase}${modeTag}_${timestamp}_summary.json"
    $reportDir = Join-Path $outRoot "reports\${planBase}${modeTag}_${timestamp}"

    New-Item -ItemType Directory -Force -Path (Split-Path $jtlFile) | Out-Null
    New-Item -ItemType Directory -Force -Path (Split-Path $reportDir) | Out-Null

    # Nếu chạy Plan 03-full, chuẩn bị tiền điều kiện thật 3.000 SV (pre-auth + event + pre-reg + open-model schedule)
    $p1Meta = $null
    if ($code -eq "03-full") {
        $prepScript = Join-Path $scriptDir "prepare-p1-full-scale.ps1"
        $p1Meta = & $prepScript -Mode $P1Mode -HostName $HostName -Port $Port -Protocol $Protocol `
            -DataDir $dataDir -FixturesDir $fixturesDir -ResultsDir $resultsDir -Timestamp $timestamp `
            -StudentCount $P1CheckInUsers
    }

    # Nếu chạy Plan 06, dọn trước các bản ghi p3_* tồn dư để CSV & XLSX commit đo đúng thao tác CREATE
    if ($code -eq "06" -and (-not $SkipP3Cleanup)) {
        Invoke-P3PostgresCleanup
    }

    Write-Host ("[RUN] Thực thi Plan {0} ({1}{2}) {3}..." -f $code, $planFile, $modeTag, ($(if ($SmokeMode) { "[SmokeMode]" } else { "" }))) -ForegroundColor Cyan

    $jmeterArgs = @(
        "-n",
        "-t", $planPath,
        "-q", $configFile,
        "-l", $jtlFile,
        "-e", "-o", $reportDir,
        "-Jhost=$HostName",
        "-Jport=$Port",
        "-Jprotocol=$Protocol",
        "-JdataDir=$dataDir",
        "-Jthreads=$Threads",
        "-Jduration=$Duration",
        "-JburstUsers=$BurstUsers",
        "-JquotaTotal=$QuotaTotal",
        "-Jp1CheckInUsers=$P1CheckInUsers",
        "-Jp1ReadUsers=$P1ReadUsers",
        "-Jp1Workers=$P1Workers",
        "-Jp1ReadDuration=$P1ReadDuration",
        "-Jp1Mode=$P1Mode",
        "-JstressThreads=$StressThreads",
        "-JtargetRpm=$TargetRpm",
        "-Jp2Users=$P2Users",
        "-Jp2ImagePath=$p2ImagePath",
        "-Jp3CsvPath=$p3CsvPath",
        "-Jp3XlsxPath=$p3XlsxPath",
        "-Jp3ExpectedTotal=$P3RowCount",
        "-Jp3ExpectedValid=$p3ExpectedValid",
        "-Jp3ExpectedErrors=$p3ExpectedErrors",
        "-Jp3ExportEventId=$P3ExportEventId",
        "-Jp3ExportExpectedRows=$P3ExportExpectedRows",
        "-Jp3ExportLoops=$P3ExportLoops"
    )
    if ($null -ne $p1Meta) {
        $jmeterArgs += @(
            "-Jp1EventId=$($p1Meta.eventId)",
            "-Jp1SchedulePath=$($p1Meta.schedulePath)",
            "-Jp1ReadTokensPath=$($p1Meta.readTokensPath)",
            "-Jp1TotalStudents=$($p1Meta.studentCount)",
            "-Jp1ExpectedReplays=$($p1Meta.expectedReplays)"
        )
    }

    $telJob = $null
    if ($CollectTelemetry) {
        $telJob = Start-TelemetryCollector -CsvPath $telCsv
    }
    try {
        if ($runner.Mode -eq "cli") {
            $jmExit = Invoke-NativeCommand $runner.Path $jmeterArgs
        } else {
            $jmeterLog = Join-Path $resultsDir "${planBase}${modeTag}_${timestamp}.jmeter.log"
            $javaArgs = @("-Xms512m", "-Xmx2048m", "-jar", $runner.Path, "-d", $runner.Home, "-j", $jmeterLog) + $jmeterArgs
            $jmExit = Invoke-NativeCommand $jmeterJava $javaArgs
        }
    } finally {
        if ($null -ne $telJob) {
            Stop-TelemetryCollector -Job $telJob -CsvPath $telCsv -SummaryJsonPath $telJson
        }
    }

    if ($jmExit -ne 0) {
        Write-Host "[WARN] JMeter process thoát với mã $jmExit cho Plan $code." -ForegroundColor Red
        $allPassed = $false
    }

    $slaOk = Evaluate-SlaReport -PlanCode $code -CsvResultPath $jtlFile -JsonSummaryPath $slaJson
    if (-not $slaOk) {
        $allPassed = $false
    }

    if ($code -eq "03-full" -and $null -ne $p1Meta) {
        $dbRes = Invoke-P1FullDbVerify -EventId $p1Meta.eventId -OutJsonPath $dbVerJson
        if ($null -ne $dbRes -and ($dbRes.duplicateAccepted -gt 0 -or $dbRes.overbooking)) {
            Write-Host "[GATE FAIL] Vi phạm bất biến DB trên sự kiện P1 $($p1Meta.eventId)!" -ForegroundColor Red
            $allPassed = $false
        }
        if (-not $KeepP1Tokens) {
            Remove-P1TokenFiles
        }
    }

    Write-Host "[REPORT] HTML Dashboard: $reportDir\index.html" -ForegroundColor Green
    Write-Host "[REPORT] SLA JSON      : $slaJson" -ForegroundColor Green

    if ($code -eq "06" -and (-not $SkipP3Cleanup)) {
        Invoke-P3PostgresCleanup
    }
}

if ($CleanupAfterRun) {
    Invoke-FullPerfCleanup
}

if (-not $allPassed) {
    Write-Host "[GATE FAIL] Một hoặc nhiều kịch bản JMeter vi phạm tiêu chí SLA (xem bảng chi tiết ở trên)." -ForegroundColor Red
    exit 1
}

Write-Host "[GATE PASS] Toàn bộ kịch bản JMeter đã chọn đều ĐẠT tiêu chí SLA!" -ForegroundColor Green
exit 0
