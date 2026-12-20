<#
.SYNOPSIS
    Chuẩn bị tiền điều kiện tải toàn phần P1 (3.000 SV / 60s / đỉnh 100 req/s) cho JMeter Plan 03b (QE-46).

.DESCRIPTION
    Thực hiện ngoài cửa sổ đo 60s P1 theo SRS v1.2 Bảng 4.1 ("3.000 sinh viên Registered khác nhau gửi một yêu cầu QR/GPS hợp lệ trong 60 giây"):
      - Phase A: Xác thực thật 3.000 sinh viên qua POST /api/v1/auth/login (hoặc tái sử dụng p1_tokens.csv nếu token đầu còn HTTP 200 ở /auth/me).
      - Phase B: Tạo, xem trước và công bố sự kiện chuyên dụng [JMETER-P1-FULL-QR|GPS] cho toàn bộ các lớp.
      - Phase C: Đăng ký thật 3.000 sinh viên qua POST /api/v1/events/{id}/registrations (lưu thống kê đầy đủ không loại mẫu chậm).
      - Phase D: Sinh tệp lịch phát open-model p1_checkin_schedule.csv (40 req/s x 25s -> 100 req/s x 10s -> 40 req/s x 25s,
                 300 live idempotency replay) và p1_read_tokens.csv (100 SV cuối).

    BẢO MẬT (R7):
      - Tuyệt đối không in JWT ra stdout/log/JSON kết quả.
      - Các tệp token chỉ lưu dưới target/jmeter/fixtures/ (đã gitignore) và bị xóa ngay sau khi hoàn tất chạy JMeter.
#>
param(
    [ValidateSet("qr", "gps")]
    [string]$Mode = "qr",
    [string]$HostName = "localhost",
    [int]$Port = 8080,
    [string]$Protocol = "http",
    [string]$DataDir = "",
    [string]$FixturesDir = "",
    [string]$ResultsDir = "",
    [string]$Timestamp = "",
    [string]$DemoPassword = "Demo@12345",
    [int]$StudentCount = 3000,
    [int]$LoginWorkers = 12,
    [int]$RegWorkers = 16
)

$ErrorActionPreference = "Stop"

Add-Type -AssemblyName System.Net.Http
[System.Net.ServicePointManager]::DefaultConnectionLimit = 200

$scriptDir  = Split-Path -Parent $MyInvocation.MyCommand.Path
$jmeterRoot = Split-Path -Parent $scriptDir
$beRoot     = (Resolve-Path (Join-Path $jmeterRoot "..\..\..\..")).Path

if ([string]::IsNullOrWhiteSpace($DataDir))     { $DataDir = Join-Path $jmeterRoot "data" }
if ([string]::IsNullOrWhiteSpace($FixturesDir)) { $FixturesDir = Join-Path $beRoot "target\jmeter\fixtures" }
if ([string]::IsNullOrWhiteSpace($ResultsDir))  { $ResultsDir = Join-Path $beRoot "target\jmeter\results" }
if ([string]::IsNullOrWhiteSpace($Timestamp))   { $Timestamp = Get-Date -Format "yyyyMMdd_HHmmss" }

New-Item -ItemType Directory -Force -Path $FixturesDir | Out-Null
New-Item -ItemType Directory -Force -Path $ResultsDir | Out-Null

$baseUrl         = "${Protocol}://${HostName}:${Port}"
$perfCsvPath     = Join-Path $DataDir "perf_students.csv"
$tokensCsvPath   = Join-Path $FixturesDir "p1_tokens.csv"
$scheduleCsvPath = Join-Path $FixturesDir "p1_checkin_schedule.csv"
$readTokensPath  = Join-Path $FixturesDir "p1_read_tokens.csv"
$metaJsonPath    = Join-Path $FixturesDir ("p1_prepared_{0}.json" -f $Mode)
$warmupJsonPath  = Join-Path $ResultsDir ("p1_login_warmup_{0}.json" -f $Timestamp)
$preregJsonPath  = Join-Path $ResultsDir ("p1_prereg_{0}_{1}.json" -f $Mode, $Timestamp)

if (-not (Test-Path -LiteralPath $perfCsvPath)) {
    throw "Không tìm thấy tệp dữ liệu sinh viên: $perfCsvPath. Hãy chạy scripts\load-qa-dataset.ps1 trước."
}

function Get-Pct([double[]]$Sorted, [double]$Pct) {
    if (-not $Sorted -or $Sorted.Count -eq 0) { return 0.0 }
    $idx = [Math]::Min($Sorted.Count - 1, [Math]::Max(0, [int][Math]::Ceiling($Pct * $Sorted.Count) - 1))
    return [Math]::Round($Sorted[$idx], 1)
}

function Invoke-JsonPost([System.Net.Http.HttpClient]$Client, [string]$Url, [string]$BodyJson, [string]$Bearer = "", [string]$IdempotencyKey = "") {
    $req = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Post, $Url)
    try {
        if (-not [string]::IsNullOrEmpty($Bearer)) {
            [void]$req.Headers.TryAddWithoutValidation("Authorization", "Bearer $Bearer")
        }
        if (-not [string]::IsNullOrEmpty($IdempotencyKey)) {
            [void]$req.Headers.TryAddWithoutValidation("Idempotency-Key", $IdempotencyKey)
        }
        if ($null -ne $BodyJson) {
            $req.Content = New-Object System.Net.Http.StringContent($BodyJson, [System.Text.Encoding]::UTF8, "application/json")
        }
        $resp = $Client.SendAsync($req).GetAwaiter().GetResult()
        $text = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        return @{ Status = [int]$resp.StatusCode; Body = $text }
    } finally {
        $req.Dispose()
    }
}

function Invoke-JsonGet([System.Net.Http.HttpClient]$Client, [string]$Url, [string]$Bearer = "") {
    $req = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Get, $Url)
    try {
        if (-not [string]::IsNullOrEmpty($Bearer)) {
            [void]$req.Headers.TryAddWithoutValidation("Authorization", "Bearer $Bearer")
        }
        $resp = $Client.SendAsync($req).GetAwaiter().GetResult()
        $text = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        return @{ Status = [int]$resp.StatusCode; Body = $text }
    } finally {
        $req.Dispose()
    }
}

# ==============================================================================
# Phase A: Real Pre-Authentication of 3,000 Students (reusable within session)
# ==============================================================================
$allStudents = @(Import-Csv -LiteralPath $perfCsvPath)
if ($allStudents.Count -lt $StudentCount) {
    throw "perf_students.csv chỉ có $($allStudents.Count) sinh viên, cần ít nhất $StudentCount."
}
$selectedStudents = @($allStudents | Select-Object -First $StudentCount)

$tokens = New-Object 'System.Collections.Generic.List[object]'
$reuseTokens = $false

if (Test-Path -LiteralPath $tokensCsvPath) {
    $existingLines = @(Import-Csv -LiteralPath $tokensCsvPath)
    if ($existingLines.Count -ge $StudentCount) {
        $probeClient = New-Object System.Net.Http.HttpClient
        $probeClient.Timeout = [TimeSpan]::FromSeconds(10)
        try {
            $firstTok = $existingLines[0].accessToken
            $lastTok  = $existingLines[$StudentCount - 1].accessToken
            $r1 = Invoke-JsonGet -Client $probeClient -Url "$baseUrl/api/v1/auth/me" -Bearer $firstTok
            $r2 = Invoke-JsonGet -Client $probeClient -Url "$baseUrl/api/v1/auth/me" -Bearer $lastTok
            if ($r1.Status -eq 200 -and $r2.Status -eq 200) {
                $reuseTokens = $true
                for ($i = 0; $i -lt $StudentCount; $i++) {
                    $tokens.Add([pscustomobject]@{
                        Index       = $i
                        LoginId     = [string]$existingLines[$i].loginId
                        AccessToken = [string]$existingLines[$i].accessToken
                    })
                }
                Write-Host "[P1-PREP] Tái sử dụng p1_tokens.csv hợp lệ ($StudentCount tài khoản đã xác thực /auth/me -> 200)." -ForegroundColor Green
            }
        } catch {
            $reuseTokens = $false
        } finally {
            $probeClient.Dispose()
        }
    }
}

if (-not $reuseTokens) {
    Write-Host "[P1-PREP] Phase A: Đăng nhập thật $StudentCount sinh viên qua $LoginWorkers worker song song (POST /api/v1/auth/login)..." -ForegroundColor Cyan

    $loginBag = [System.Collections.Concurrent.ConcurrentBag[object]]::new()
    $nextIdx  = [ref]0
    $queue    = [System.Collections.Concurrent.ConcurrentQueue[object]]::new()
    for ($i = 0; $i -lt $StudentCount; $i++) {
        $queue.Enqueue([pscustomobject]@{
            Index    = $i
            LoginId  = [string]$selectedStudents[$i].loginId
            Password = [string]$selectedStudents[$i].password
        })
    }

    $iss = [System.Management.Automation.Runspaces.InitialSessionState]::CreateDefault()
    $pool = [System.Management.Automation.Runspaces.RunspaceFactory]::CreateRunspacePool(1, $LoginWorkers, $iss, $Host)
    $pool.Open()
    $jobs = New-Object 'System.Collections.Generic.List[object]'

    $loginScript = {
        param($Queue, $ResultBag, $LoginUrl)
        Add-Type -AssemblyName System.Net.Http
        $handler = New-Object System.Net.Http.HttpClientHandler
        $handler.UseCookies = $false
        $client = New-Object System.Net.Http.HttpClient($handler)
        $client.Timeout = [TimeSpan]::FromSeconds(30)
        try {
            $item = $null
            while ($Queue.TryDequeue([ref]$item)) {
                $sw = [System.Diagnostics.Stopwatch]::StartNew()
                $status = 0
                $token = ""
                $err = ""
                try {
                    $payload = '{"loginId":"' + $item.LoginId + '","password":"' + $item.Password + '"}'
                    $content = New-Object System.Net.Http.StringContent($payload, [System.Text.Encoding]::UTF8, "application/json")
                    $resp = $client.PostAsync($LoginUrl, $content).GetAwaiter().GetResult()
                    $status = [int]$resp.StatusCode
                    $body = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
                    $content.Dispose()
                    if ($status -eq 200) {
                        $obj = $body | ConvertFrom-Json
                        $token = [string]$obj.accessToken
                        if ([string]::IsNullOrWhiteSpace($token)) {
                            $err = "EMPTY_ACCESS_TOKEN"
                        }
                    } else {
                        $err = "HTTP_$status"
                    }
                } catch {
                    $err = $_.Exception.GetType().Name
                } finally {
                    $sw.Stop()
                }
                $ResultBag.Add([pscustomobject]@{
                    Index       = $item.Index
                    LoginId     = $item.LoginId
                    AccessToken = $token
                    Status      = $status
                    ElapsedMs   = $sw.Elapsed.TotalMilliseconds
                    Error       = $err
                })
            }
        } finally {
            $client.Dispose()
            $handler.Dispose()
        }
    }

    $wallSw = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        for ($w = 0; $w -lt $LoginWorkers; $w++) {
            $ps = [System.Management.Automation.PowerShell]::Create()
            $ps.RunspacePool = $pool
            [void]$ps.AddScript($loginScript).AddArgument($queue).AddArgument($loginBag).AddArgument("$baseUrl/api/v1/auth/login")
            $jobs.Add(@{ Ps = $ps; Handle = $ps.BeginInvoke() })
        }
        foreach ($j in $jobs) {
            [void]$j.Ps.EndInvoke($j.Handle)
            $j.Ps.Dispose()
        }
    } finally {
        $wallSw.Stop()
        $pool.Close()
        $pool.Dispose()
    }

    $loginResults = @($loginBag.ToArray() | Sort-Object Index)
    $loginFails = @($loginResults | Where-Object { $_.Status -ne 200 -or [string]::IsNullOrWhiteSpace($_.AccessToken) })
    $loginTimes = [double[]]($loginResults | ForEach-Object { [double]$_.ElapsedMs } | Sort-Object)
    $loginWallSec = [Math]::Round($wallSw.Elapsed.TotalSeconds, 2)
    $loginStats = [ordered]@{
        phase     = "login_warmup"
        count     = $loginResults.Count
        succeeded = ($loginResults.Count - $loginFails.Count)
        failures  = $loginFails.Count
        workers   = $LoginWorkers
        wallSec   = $loginWallSec
        rps       = [Math]::Round($loginResults.Count / [Math]::Max(0.1, $wallSw.Elapsed.TotalSeconds), 2)
        minMs     = [Math]::Round($loginTimes[0], 1)
        avgMs     = [Math]::Round(($loginTimes | Measure-Object -Average).Average, 1)
        p50Ms     = Get-Pct $loginTimes 0.50
        p95Ms     = Get-Pct $loginTimes 0.95
        p99Ms     = Get-Pct $loginTimes 0.99
        maxMs     = [Math]::Round($loginTimes[$loginTimes.Count - 1], 1)
        recordedAt = (Get-Date).ToString("o")
    }
    ($loginStats | ConvertTo-Json -Depth 4) | Set-Content -Path $warmupJsonPath -Encoding UTF8

    if ($loginFails.Count -gt 0) {
        $sampleErr = ($loginFails | Select-Object -First 5 | ForEach-Object { "$($_.LoginId):$($_.Error)" }) -join ", "
        throw "Phase A thất bại: $($loginFails.Count)/$StudentCount đăng nhập lỗi (mẫu: $sampleErr). Xem $warmupJsonPath."
    }

    # Ghi p1_tokens.csv (UTF-8 no BOM, KHÔNG in nội dung ra log/stdout)
    $tokLines = New-Object 'System.Collections.Generic.List[string]' ($StudentCount + 1)
    $tokLines.Add("loginId,accessToken")
    foreach ($r in $loginResults) {
        $tokLines.Add("$($r.LoginId),$($r.AccessToken)")
        $tokens.Add([pscustomobject]@{
            Index       = $r.Index
            LoginId     = $r.LoginId
            AccessToken = $r.AccessToken
        })
    }
    [System.IO.File]::WriteAllLines($tokensCsvPath, $tokLines, [System.Text.UTF8Encoding]::new($false))
    Write-Host ("[P1-PREP] Phase A PASS: {0}/{0} logins trong {1}s ({2} req/s | avg={3}ms, p95={4}ms, p99={5}ms, max={6}ms)" -f $loginStats.count, $loginStats.wallSec, $loginStats.rps, $loginStats.avgMs, $loginStats.p95Ms, $loginStats.p99Ms, $loginStats.maxMs) -ForegroundColor Green
}

# ==============================================================================
# Phase B: Create, Preview & Publish Dedicated P1 Event
# ==============================================================================
Write-Host "[P1-PREP] Phase B: Tạo, xem trước và công bố sự kiện [JMETER-P1-FULL-$($Mode.ToUpper())]..." -ForegroundColor Cyan
$ownerHandler = New-Object System.Net.Http.HttpClientHandler
$ownerHandler.UseCookies = $false
$ownerClient = New-Object System.Net.Http.HttpClient($ownerHandler)
$ownerClient.Timeout = [TimeSpan]::FromSeconds(30)

$eventId = ""
$ownerToken = ""
try {
    $ownerLoginBody = (@{ loginId = "owner01"; password = $DemoPassword } | ConvertTo-Json -Compress)
    $ownerLoginRes = Invoke-JsonPost -Client $ownerClient -Url "$baseUrl/api/v1/auth/login" -BodyJson $ownerLoginBody
    if ($ownerLoginRes.Status -ne 200) {
        throw "Đăng nhập owner01 thất bại: HTTP $($ownerLoginRes.Status)"
    }
    $ownerToken = [string](($ownerLoginRes.Body | ConvertFrom-Json).accessToken)

    $classesRes = Invoke-JsonGet -Client $ownerClient -Url "$baseUrl/api/v1/classes" -Bearer $ownerToken
    if ($classesRes.Status -ne 200) {
        throw "GET /api/v1/classes thất bại: HTTP $($classesRes.Status)"
    }
    $classIds = @(($classesRes.Body | ConvertFrom-Json) | ForEach-Object { [string]$_.id } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    if ($classIds.Count -eq 0) {
        $classIds = @("00000000-0000-0000-0000-000000000001")
    }

    $nowUtc = [DateTimeOffset]::UtcNow
    $quotaTotal = [Math]::Max(3600, $StudentCount + 600)
    $createObj = [ordered]@{
        title                = "[JMETER-P1-FULL-$($Mode.ToUpper())] Điểm danh Tập trung $StudentCount SV $Timestamp"
        description          = "Sự kiện kiểm thử tải toàn phần P1 QE-46 ($($Mode.ToUpper()), $StudentCount SV)"
        location             = "Sân vận động Trung tâm - Trường ĐH Quy Nhơn"
        startAt              = $nowUtc.AddMinutes(-10).ToString("yyyy-MM-ddTHH:mm:ssZ")
        endAt                = $nowUtc.AddHours(4).ToString("yyyy-MM-ddTHH:mm:ssZ")
        registrationDeadline = $nowUtc.AddHours(2).ToString("yyyy-MM-ddTHH:mm:ssZ")
        attendanceOpenAt     = $nowUtc.AddMinutes(-10).ToString("yyyy-MM-ddTHH:mm:ssZ")
        attendanceCloseAt    = $nowUtc.AddHours(4).ToString("yyyy-MM-ddTHH:mm:ssZ")
        attendanceMethod     = $(if ($Mode -eq "gps") { "GPS" } else { "DYNAMIC_QR" })
        quotaTotal           = $quotaTotal
        audienceClassIds     = $classIds
        activityType         = "Hội thảo khoa học"
        activityPoints       = 10
    }
    if ($Mode -eq "gps") {
        $createObj.gpsLat = 13.7590
        $createObj.gpsLng = 109.2190
        $createObj.allowedRadiusMeters = 100
    }

    $createRes = Invoke-JsonPost -Client $ownerClient -Url "$baseUrl/api/v1/events" -BodyJson ($createObj | ConvertTo-Json -Depth 5 -Compress) -Bearer $ownerToken
    if ($createRes.Status -ne 201 -and $createRes.Status -ne 200) {
        throw "POST /api/v1/events thất bại: HTTP $($createRes.Status) body=$($createRes.Body)"
    }
    $eventId = [string](($createRes.Body | ConvertFrom-Json).id)

    $prevRes = Invoke-JsonGet -Client $ownerClient -Url "$baseUrl/api/v1/events/$eventId/preview" -Bearer $ownerToken
    if ($prevRes.Status -ne 200) {
        throw "GET /preview thất bại: HTTP $($prevRes.Status)"
    }
    $previewVersion = [int](($prevRes.Body | ConvertFrom-Json).previewVersion)

    $pubBody = (@{ confirm = $true; previewVersion = $previewVersion } | ConvertTo-Json -Compress)
    $pubRes = Invoke-JsonPost -Client $ownerClient -Url "$baseUrl/api/v1/events/$eventId/publish" -BodyJson $pubBody -Bearer $ownerToken
    if ($pubRes.Status -ne 200) {
        throw "POST /publish thất bại: HTTP $($pubRes.Status) body=$($pubRes.Body)"
    }
    Write-Host "[P1-PREP] Phase B PASS: Đã công bố sự kiện $eventId ($($classIds.Count) lớp, quota=$quotaTotal, method=$($createObj.attendanceMethod))." -ForegroundColor Green

    # ==============================================================================
    # Phase C: Real Pre-Registration of All 3,000 Students
    # ==============================================================================
    Write-Host "[P1-PREP] Phase C: Đăng ký thật $StudentCount sinh viên vào sự kiện $eventId ($RegWorkers worker song song)..." -ForegroundColor Cyan
    $regBag = [System.Collections.Concurrent.ConcurrentBag[object]]::new()
    $regQueue = [System.Collections.Concurrent.ConcurrentQueue[object]]::new()
    foreach ($t in $tokens) {
        $regQueue.Enqueue($t)
    }

    $regIss = [System.Management.Automation.Runspaces.InitialSessionState]::CreateDefault()
    $regPool = [System.Management.Automation.Runspaces.RunspaceFactory]::CreateRunspacePool(1, $RegWorkers, $regIss, $Host)
    $regPool.Open()
    $regJobs = New-Object 'System.Collections.Generic.List[object]'

    $regScript = {
        param($Queue, $ResultBag, $RegUrl, $Ts)
        Add-Type -AssemblyName System.Net.Http
        $handler = New-Object System.Net.Http.HttpClientHandler
        $handler.UseCookies = $false
        $client = New-Object System.Net.Http.HttpClient($handler)
        $client.Timeout = [TimeSpan]::FromSeconds(30)
        try {
            $item = $null
            while ($Queue.TryDequeue([ref]$item)) {
                $sw = [System.Diagnostics.Stopwatch]::StartNew()
                $status = 0
                $regStatus = ""
                $err = ""
                try {
                    $req = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Post, $RegUrl)
                    [void]$req.Headers.TryAddWithoutValidation("Authorization", "Bearer $($item.AccessToken)")
                    [void]$req.Headers.TryAddWithoutValidation("Idempotency-Key", "p1full-reg-$Ts-$($item.LoginId)")
                    $resp = $client.SendAsync($req).GetAwaiter().GetResult()
                    $status = [int]$resp.StatusCode
                    $body = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
                    $req.Dispose()
                    if ($status -eq 201 -or $status -eq 200) {
                        $obj = $body | ConvertFrom-Json
                        $regStatus = [string]$obj.status
                        if ($regStatus -ne "REGISTERED") {
                            $err = "STATUS_$regStatus"
                        }
                    } else {
                        $err = "HTTP_$status"
                    }
                } catch {
                    $err = $_.Exception.GetType().Name
                } finally {
                    $sw.Stop()
                }
                $ResultBag.Add([pscustomobject]@{
                    Index     = $item.Index
                    LoginId   = $item.LoginId
                    Status    = $status
                    RegStatus = $regStatus
                    ElapsedMs = $sw.Elapsed.TotalMilliseconds
                    Error     = $err
                })
            }
        } finally {
            $client.Dispose()
            $handler.Dispose()
        }
    }

    $regWallSw = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        for ($w = 0; $w -lt $RegWorkers; $w++) {
            $ps = [System.Management.Automation.PowerShell]::Create()
            $ps.RunspacePool = $regPool
            [void]$ps.AddScript($regScript).AddArgument($regQueue).AddArgument($regBag).AddArgument("$baseUrl/api/v1/events/$eventId/registrations").AddArgument($Timestamp)
            $regJobs.Add(@{ Ps = $ps; Handle = $ps.BeginInvoke() })
        }
        foreach ($j in $regJobs) {
            [void]$j.Ps.EndInvoke($j.Handle)
            $j.Ps.Dispose()
        }
    } finally {
        $regWallSw.Stop()
        $regPool.Close()
        $regPool.Dispose()
    }

    $regResults = @($regBag.ToArray())
    $regFails = @($regResults | Where-Object { ($_.Status -ne 201 -and $_.Status -ne 200) -or $_.RegStatus -ne "REGISTERED" })
    $regTimes = [double[]]($regResults | ForEach-Object { [double]$_.ElapsedMs } | Sort-Object)
    $regWallSec = [Math]::Round($regWallSw.Elapsed.TotalSeconds, 2)
    $regStats = [ordered]@{
        phase      = "p1_preregistration"
        mode       = $Mode
        eventId    = $eventId
        total      = $regResults.Count
        registered = ($regResults.Count - $regFails.Count)
        errors     = $regFails.Count
        workers    = $RegWorkers
        wallSec    = $regWallSec
        rps        = [Math]::Round($regResults.Count / [Math]::Max(0.1, $regWallSw.Elapsed.TotalSeconds), 2)
        minMs      = [Math]::Round($regTimes[0], 1)
        avgMs      = [Math]::Round(($regTimes | Measure-Object -Average).Average, 1)
        p50Ms      = Get-Pct $regTimes 0.50
        p95Ms      = Get-Pct $regTimes 0.95
        p99Ms      = Get-Pct $regTimes 0.99
        maxMs      = [Math]::Round($regTimes[$regTimes.Count - 1], 1)
        recordedAt = (Get-Date).ToString("o")
    }
    ($regStats | ConvertTo-Json -Depth 4) | Set-Content -Path $preregJsonPath -Encoding UTF8

    if ($regFails.Count -gt 0) {
        $sampleErr = ($regFails | Select-Object -First 5 | ForEach-Object { "$($_.LoginId):$($_.Error)" }) -join ", "
        throw "Phase C thất bại: $($regFails.Count)/$StudentCount đăng ký lỗi (mẫu: $sampleErr). Xem $preregJsonPath."
    }

    $detailRes = Invoke-JsonGet -Client $ownerClient -Url "$baseUrl/api/v1/events/$eventId" -Bearer $ownerToken
    $actualReg = [int](($detailRes.Body | ConvertFrom-Json).registeredCount)
    if ($actualReg -ne $StudentCount) {
        throw "Phase C kiểm tra bất biến thất bại: registeredCount=$actualReg != expected=$StudentCount"
    }
    Write-Host ("[P1-PREP] Phase C PASS: registeredCount={0}/{1} trong {2}s ({3} req/s | avg={4}ms, p95={5}ms, p99={6}ms, max={7}ms)" -f $actualReg, $StudentCount, $regStats.wallSec, $regStats.rps, $regStats.avgMs, $regStats.p95Ms, $regStats.p99Ms, $regStats.maxMs) -ForegroundColor Green
} finally {
    $ownerClient.Dispose()
    $ownerHandler.Dispose()
}

# ==============================================================================
# Phase D: Generate Open-Model Arrival CSV (40 -> 100 [10s] -> 40 req/s) & Read CSV
# ==============================================================================
$wave1End = [int][Math]::Floor($StudentCount / 3)
$wave2End = [int][Math]::Floor(($StudentCount * 2) / 3)
$wave3Count = $StudentCount - $wave2End
$wave2Count = $wave2End - $wave1End

$schedLines = New-Object 'System.Collections.Generic.List[string]' ($StudentCount + 1)
$schedLines.Add("seq,loginId,accessToken,offsetMs,doReplay")
$expectedReplays = 0

for ($i = 0; $i -lt $StudentCount; $i++) {
    $seq = $i + 1
    if ($StudentCount -eq 3000) {
        if ($i -lt 1000) {
            $offsetMs = $i * 25
        } elseif ($i -lt 2000) {
            $offsetMs = 25000 + (($i - 1000) * 10)
        } else {
            $offsetMs = 35000 + (($i - 2000) * 25)
        }
    } else {
        if ($i -lt $wave1End) {
            $offsetMs = [int][Math]::Floor(($i * 25000.0) / [Math]::Max(1, $wave1End))
        } elseif ($i -lt $wave2End) {
            $offsetMs = 25000 + [int][Math]::Floor((($i - $wave1End) * 10000.0) / [Math]::Max(1, $wave2Count))
        } else {
            $offsetMs = 35000 + [int][Math]::Floor((($i - $wave2End) * 25000.0) / [Math]::Max(1, $wave3Count))
        }
    }
    $doReplay = if (($seq % 10) -eq 0) { $expectedReplays++; "true" } else { "false" }
    $t = $tokens[$i]
    $schedLines.Add("$seq,$($t.LoginId),$($t.AccessToken),$offsetMs,$doReplay")
}
[System.IO.File]::WriteAllLines($scheduleCsvPath, $schedLines, [System.Text.UTF8Encoding]::new($false))

$readCount = [Math]::Min(100, $StudentCount)
$readStart = $StudentCount - $readCount
$readLines = New-Object 'System.Collections.Generic.List[string]' ($readCount + 1)
$readLines.Add("loginId,accessToken")
for ($i = $readStart; $i -lt $StudentCount; $i++) {
    $t = $tokens[$i]
    $readLines.Add("$($t.LoginId),$($t.AccessToken)")
}
[System.IO.File]::WriteAllLines($readTokensPath, $readLines, [System.Text.UTF8Encoding]::new($false))

$metaObj = [ordered]@{
    eventId         = $eventId
    mode            = $Mode
    studentCount    = $StudentCount
    expectedReplays = $expectedReplays
    readSessionCount = $readCount
    schedulePath    = $scheduleCsvPath
    readTokensPath  = $readTokensPath
    warmupJsonPath  = $warmupJsonPath
    preregJsonPath  = $preregJsonPath
    preparedAt      = (Get-Date).ToString("o")
}
($metaObj | ConvertTo-Json -Depth 4) | Set-Content -Path $metaJsonPath -Encoding UTF8

Write-Host "[P1-PREP] Phase D PASS: Đã tạo lịch open-model 60s ($StudentCount lượt, $expectedReplays replay, $readCount phiên đọc). Metadata: $metaJsonPath" -ForegroundColor Green
return [pscustomobject]$metaObj
