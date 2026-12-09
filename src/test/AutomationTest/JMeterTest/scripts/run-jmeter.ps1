<#
.SYNOPSIS
    Chạy bộ kiểm thử hiệu năng Apache JMeter 5.6.3 (01..06) cho QNU-Events Backend và đánh giá SLA từng API (SRS v1.2 §4.1 / QE-85 / QE-53).

.DESCRIPTION
    - Hỗ trợ đầy đủ 6 kịch bản:
        01 : Baseline Read & Auth Load
        02 : Registration Quota Burst & Waitlist FIFO (QE-39)
        03 : P1 Concentrated Check-in (QR/GPS via -P1Mode qr|gps) & Concurrent Read
        04 : Stress & Spike Resilience
        05 : P2 Concurrent 2MB Evidence Upload (NFR-PERF-004)
        06 : P3 3,000-Row Student Import CSV & XLSX (NFR-PERF-005)
        all: Chạy tuần tự cả 6 kịch bản (01 -> 06)
    - Tự động sinh fixture P2 (2MB JPEG) và P3 (CSV & XLSX 0 PII) bằng generate-p2-p3-fixtures.ps1 khi chạy Plan 05/06/all.
    - Chấm SLA theo từng API giữ nguyên 100% mẫu chậm/timeout, tách biệt Lỗi kỹ thuật (5xx/timeout/429/assertion) khỏi Từ chối nghiệp vụ (4xx),
      tách thời gian truyền vs thời gian server cho P2, xuất tóm tắt JSON và trả về mã thoát khác 0 khi có vi phạm SLA.
    - Sau khi chạy Plan 06, tự động dọn bản ghi sinh viên tổng hợp p3_* bằng docker compose exec postgres psql (tôn trọng trg_audit_logs_immutable).

.EXAMPLE
    # Chạy smoke nhanh toàn bộ 6 kịch bản (01..06) cho Sprint 2 QE-85
    .\run-jmeter.ps1 -Plan all -SmokeMode -CleanupAfterRun

    # Chạy riêng P1 chế độ GPS
    .\run-jmeter.ps1 -Plan 03 -P1Mode gps -P1CheckInUsers 20 -P1ReadUsers 10 -Duration 30

    # Chạy P2 chuẩn 20 x 2MB đồng thời
    .\run-jmeter.ps1 -Plan 05 -P2Users 20

    # Chạy P3 chuẩn 3.000 dòng CSV & XLSX
    .\run-jmeter.ps1 -Plan 06 -P3RowCount 3000
#>
param(
    [ValidateSet("01", "02", "03", "04", "05", "06", "all")]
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
    [ValidateSet("qr", "gps")]
    [string]$P1Mode = "qr",
    [int]$StressThreads = 60,
    [int]$TargetRpm = 6000,
    [int]$P2Users = 20,
    [int]$P3RowCount = 3000,
    [int]$GenerateCsvCount = 0,
    [string]$JavaExe = "",
    [switch]$SkipP3Cleanup,
    [switch]$CleanupAfterRun
)

$ErrorActionPreference = "Stop"

# Áp dụng mặc định SmokeMode nếu người dùng không ghi đè tham số riêng
if ($SmokeMode) {
    if (-not $PSBoundParameters.ContainsKey("Threads"))        { $Threads = 10 }
    if (-not $PSBoundParameters.ContainsKey("Duration"))       { $Duration = 20 }
    if (-not $PSBoundParameters.ContainsKey("BurstUsers"))     { $BurstUsers = 15 }
    if (-not $PSBoundParameters.ContainsKey("QuotaTotal"))     { $QuotaTotal = 5 }
    if (-not $PSBoundParameters.ContainsKey("P1CheckInUsers")) { $P1CheckInUsers = 15 }
    if (-not $PSBoundParameters.ContainsKey("P1ReadUsers"))    { $P1ReadUsers = 10 }
    if (-not $PSBoundParameters.ContainsKey("StressThreads"))  { $StressThreads = 20 }
    if (-not $PSBoundParameters.ContainsKey("TargetRpm"))      { $TargetRpm = 2400 }
    if (-not $PSBoundParameters.ContainsKey("P2Users"))        { $P2Users = 5 }
    if (-not $PSBoundParameters.ContainsKey("P3RowCount"))     { $P3RowCount = 300 }
}

$scriptDir   = Split-Path -Parent $MyInvocation.MyCommand.Path
$jmeterRoot  = Split-Path -Parent $scriptDir
$beRoot      = (Resolve-Path (Join-Path $jmeterRoot "..\..\..\..")).Path
$plansDir    = Join-Path $jmeterRoot "plans"
$dataDir     = Join-Path $jmeterRoot "data"
$configFile  = Join-Path $jmeterRoot "config\user.properties"
$outRoot     = Join-Path $beRoot "target\jmeter"
$fixturesDir = Join-Path $outRoot "fixtures"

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
    Write-Error "Không thể kết nối Backend tại $healthUrl. Hãy khởi động PostgreSQL và chạy '.\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=dev' trước."
    exit 1
}

$planMap = [ordered]@{
    "01" = "01-baseline-read-and-auth-load.jmx"
    "02" = "02-registration-quota-burst.jmx"
    "03" = "03-p1-dynamic-qr-checkin-load.jmx"
    "04" = "04-stress-and-spike-test.jmx"
    "05" = "05-p2-evidence-upload-load.jmx"
    "06" = "06-p3-student-import-load.jmx"
}

$selectedCodes = if ($Plan -eq "all") { @("01", "02", "03", "04", "05", "06") } else { @($Plan) }

# Tự động sinh fixture P2 & P3 nếu chạy Plan 05 hoặc 06
if (($selectedCodes -contains "05") -or ($selectedCodes -contains "06")) {
    $genScript = Join-Path $scriptDir "generate-p2-p3-fixtures.ps1"
    Write-Host "[FIXTURE] Chuẩn bị dữ liệu fixture P2 (2MB JPEG) & P3 ($P3RowCount dòng CSV/XLSX)..." -ForegroundColor Cyan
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

    # HTTP 5xx, 429 quá tải, hoặc lỗi mạng/timeout (Non HTTP response code) luôn là lỗi kỹ thuật
    if (-not $isNumeric) { return $true }
    if ($numCode -ge 500 -or $numCode -eq 429) { return $true }
    # Nếu là 4xx khác 429: chỉ coi là business rejection (không gộp vào TechErr), trừ khi là Setup/Verify
    if ($numCode -ge 400 -and $numCode -lt 500) { return $false }
    # Các lỗi assertion trên HTTP 2xx/3xx (vd bất biến OVERBOOKING, PENDING->ACCEPTED, ImportReport sai) là lỗi kỹ thuật/gate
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
    Write-Host ("{0,-58} {1,6} {2,7} {3,7} {4,7} {5,7} {6,7} {7,6} {8}" -f "API Label", "N", "RPS", "Avg", "p95", "p99", "Tech%", "B4xx", "Gate") -ForegroundColor Cyan
    Write-Host ("-" * 116)

    foreach ($g in $groups) {
        $label = $g.Name
        $items = @($g.Group)
        $n = $items.Count
        $isControl = $label.StartsWith("[Setup]") -or $label.StartsWith("[Verify]")

        $times = [double[]]($items | ForEach-Object { [double]$_.elapsed } | Sort-Object)
        $avg = [Math]::Round(($times | Measure-Object -Average).Average, 1)
        $p95 = Get-Percentile $times 0.95
        $p99 = Get-Percentile $times 0.99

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
            # P3 Student Import: <= 60.000ms, 0 lỗi kỹ thuật / assertion fail
            $maxElapsed = ($times | Measure-Object -Maximum).Maximum
            if ($assertFails -gt 0 -or $techErrCount -gt 0 -or $maxElapsed -gt 60000.0) {
                $apiPass = $false
                $reason = "FAIL(P3)"
                $violations.Add("$label P3 SLA breach: max=${maxElapsed}ms (>60000ms) or fails=$assertFails")
            }
        } else {
            # Interactive APIs (P1 / Baseline / Burst / Stress): TechErr% <= 1.0%, p95 <= 2000ms, p99 <= 5000ms
            if ($techErrPct -gt 1.0 -or $p95 -gt 2000.0 -or $p99 -gt 5000.0 -or $assertFails -gt 0) {
                $apiPass = $false
                $reason = "FAIL(P1)"
                $violations.Add("$label SLA breach: techErr=$techErrPct%, p95=${p95}ms, p99=${p99}ms, fails=$assertFails")
            }
        }

        if (-not $apiPass) { $planPassed = $false }

        $shortLabel = if ($label.Length -gt 57) { $label.Substring(0, 54) + "..." } else { $label }
        $color = if ($apiPass) { "Green" } else { "Red" }
        Write-Host ("{0,-58} {1,6} {2,7} {3,7} {4,7} {5,7} {6,6}% {7,6} {8}" -f $shortLabel, $n, $rps, $avg, $p95, $p99, $techErrPct, $biz4xxCount, $reason) -ForegroundColor $color

        if ($PlanCode -eq "05" -and $label -like "P2-03*") {
            Write-Host ("   -> [P2 Breakdown] Avg Total={0}ms | Server TTFB/Latency={1}ms | Connect={2}ms | Read/Transfer Delta={3}ms" -f $avg, $avgLatency, $avgConnect, $avgTransfer) -ForegroundColor DarkCyan
        }

        $apiSummaries.Add([pscustomobject]@{
            label = $label
            samples = $n
            rps = $rps
            avgMs = $avg
            p95Ms = $p95
            p99Ms = $p99
            avgServerLatencyMs = $avgLatency
            avgConnectMs = $avgConnect
            avgTransferDeltaMs = $avgTransfer
            technicalErrors = $techErrCount
            technicalErrorPct = $techErrPct
            business4xx = $biz4xxCount
            assertionFailures = $assertFails
            passed = $apiPass
            verdict = $reason
        })
    }

    Write-Host ("-" * 116)
    $overallColor = if ($planPassed) { "Green" } else { "Red" }
    Write-Host ("  TỔNG KẾT PLAN {0}: {1} (Tổng mẫu={2}, Vi phạm={3})" -f $PlanCode, ($(if ($planPassed) { "PASS" } else { "FAIL" })), $rows.Count, $violations.Count) -ForegroundColor $overallColor
    foreach ($v in $violations) {
        Write-Host ("   ! {0}" -f $v) -ForegroundColor Red
    }
    Write-Host "====================================================================================================================`n" -ForegroundColor Yellow

    $summaryObj = [ordered]@{
        plan = $PlanCode
        csvResult = $CsvResultPath
        evaluatedAt = (Get-Date).ToString("o")
        totalSamples = $rows.Count
        passed = $planPassed
        violations = @($violations.ToArray())
        apis = @($apiSummaries.ToArray())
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
    $jtlFile   = Join-Path $outRoot "results\${planBase}_${timestamp}.csv"
    $slaJson   = Join-Path $outRoot "results\${planBase}_${timestamp}_sla.json"
    $reportDir = Join-Path $outRoot "reports\${planBase}_${timestamp}"

    New-Item -ItemType Directory -Force -Path (Split-Path $jtlFile) | Out-Null
    New-Item -ItemType Directory -Force -Path (Split-Path $reportDir) | Out-Null

    # Nếu chạy Plan 06, dọn trước các bản ghi p3_* tồn dư để CSV & XLSX commit đo đúng thao tác CREATE
    if ($code -eq "06" -and (-not $SkipP3Cleanup)) {
        Invoke-P3PostgresCleanup
    }

    Write-Host ("[RUN] Thực thi Plan {0} ({1}) {2}..." -f $code, $planFile, ($(if ($SmokeMode) { "[SmokeMode]" } else { "" }))) -ForegroundColor Cyan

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
        "-Jp1Mode=$P1Mode",
        "-JstressThreads=$StressThreads",
        "-JtargetRpm=$TargetRpm",
        "-Jp2Users=$P2Users",
        "-Jp2ImagePath=$p2ImagePath",
        "-Jp3CsvPath=$p3CsvPath",
        "-Jp3XlsxPath=$p3XlsxPath",
        "-Jp3ExpectedTotal=$P3RowCount",
        "-Jp3ExpectedValid=$p3ExpectedValid",
        "-Jp3ExpectedErrors=$p3ExpectedErrors"
    )

    if ($runner.Mode -eq "cli") {
        $jmExit = Invoke-NativeCommand $runner.Path $jmeterArgs
    } else {
        $jmeterLog = Join-Path $outRoot "results\${planBase}_${timestamp}.jmeter.log"
        $javaArgs = @("-Xms512m", "-Xmx2048m", "-jar", $runner.Path, "-d", $runner.Home, "-j", $jmeterLog) + $jmeterArgs
        $jmExit = Invoke-NativeCommand $jmeterJava $javaArgs
    }
    if ($jmExit -ne 0) {
        Write-Host "[WARN] JMeter process thoát với mã $jmExit cho Plan $code." -ForegroundColor Red
        $allPassed = $false
    }

    $slaOk = Evaluate-SlaReport -PlanCode $code -CsvResultPath $jtlFile -JsonSummaryPath $slaJson
    if (-not $slaOk) {
        $allPassed = $false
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
