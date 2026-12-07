<#
.SYNOPSIS
    Sinh bộ dữ liệu fixture tổng hợp (0 PII thật) cho kịch bản hiệu năng JMeter P2 & P3 (QE-85 / QE-53).

.DESCRIPTION
    Tạo deterministic trong thư mục target/jmeter/fixtures/ (không commit file nhị phân lớn vào git):
      1. p2-evidence-2mb.jpg       : Ảnh JPEG hợp lệ đúng 2.00 MiB (2.097.152 bytes), giải mã được qua Java ImageIO.
      2. p3-students-<N>.csv       : Tệp CSV UTF-8 (có BOM) gồm N dòng (mặc định 3.000) với dấu tiếng Việt NFC,
                                     MSSV/CCCD có số 0 đầu, mã p3_csv_* cô lập và đúng 10 dòng lỗi kiểm soát.
      3. p3-students-<N>.xlsx      : Tệp OOXML XLSX hợp lệ gồm N dòng (mặc định 3.000) với mã p3_xlsx_* cô lập,
                                     cell chuỗi (inlineStr) bảo toàn số 0 đầu và đúng 10 dòng lỗi kiểm soát.

.EXAMPLE
    .\generate-p2-p3-fixtures.ps1
    .\generate-p2-p3-fixtures.ps1 -P3RowCount 300 -OutputDir "..\..\..\target\jmeter\fixtures"
#>
param(
    [string]$OutputDir = "",
    [int]$P2SizeBytes = 2097152,
    [int]$P3RowCount = 3000,
    [string]$ClassId = "00000000-0000-0000-0000-000000000001",
    [string]$ClassCode = "K49CNTT1"
)

$ErrorActionPreference = "Stop"

if ($P3RowCount -lt 20) {
    throw "P3RowCount phải >= 20 (cần ít nhất 10 dòng hợp lệ + 10 dòng lỗi kiểm soát)."
}
if ($P2SizeBytes -lt 65536 -or $P2SizeBytes -ge 5242880) {
    throw "P2SizeBytes phải nằm trong khoảng [65536, 5242879] (< 5 MiB theo EvidenceFileValidator)."
}

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$jmeterRoot = Split-Path -Parent $scriptDir
$beRoot = (Resolve-Path (Join-Path $jmeterRoot "..\..\..\..")).Path

if ([string]::IsNullOrWhiteSpace($OutputDir)) {
    $OutputDir = Join-Path $beRoot "target\jmeter\fixtures"
}
New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null
$OutputDir = (Resolve-Path $OutputDir).Path

# ==============================================================================
# 1. Sinh ảnh JPEG hợp lệ chuẩn ImageIO dung lượng chính xác $P2SizeBytes (2 MiB)
# ==============================================================================
function New-ValidP2Jpeg([string]$FilePath, [int]$TargetBytes) {
    Add-Type -AssemblyName System.Drawing

    $width = 1200
    $height = 900
    $bmp = New-Object System.Drawing.Bitmap($width, $height, [System.Drawing.Imaging.PixelFormat]::Format24bppRgb)
    try {
        $rect = New-Object System.Drawing.Rectangle(0, 0, $width, $height)
        $bmpData = $bmp.LockBits($rect, [System.Drawing.Imaging.ImageLockMode]::WriteOnly, [System.Drawing.Imaging.PixelFormat]::Format24bppRgb)
        try {
            $stride = $bmpData.Stride
            $buf = New-Object byte[] ($stride * $height)
            # Sinh mẫu pixel xác định (gradient + nhiễu xác định không tràn số) để ảnh JPEG có nội dung thực tế
            for ($y = 0; $y -lt $height; $y++) {
                $rowOffset = $y * $stride
                $yBlue = [int](($y * 255) / $height)
                for ($x = 0; $x -lt $width; $x++) {
                    $idx = $rowOffset + ($x * 3)
                    $n = (($x * 37 + $y * 17) -bxor ($x -shl 2)) -band 0x1F
                    $buf[$idx]     = [byte](([int](($x * 255) / $width)) -band 0xFF)
                    $buf[$idx + 1] = [byte]($yBlue -band 0xFF)
                    $buf[$idx + 2] = [byte](((($x + $y) -shr 3) + $n) -band 0xFF)
                }
            }
            [System.Runtime.InteropServices.Marshal]::Copy($buf, 0, $bmpData.Scan0, $buf.Length)
        } finally {
            $bmp.UnlockBits($bmpData)
        }

        $jpegCodec = [System.Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() |
            Where-Object { $_.MimeType -eq "image/jpeg" } | Select-Object -First 1
        $encParams = New-Object System.Drawing.Imaging.EncoderParameters(1)
        $encParams.Param[0] = New-Object System.Drawing.Imaging.EncoderParameter(
            [System.Drawing.Imaging.Encoder]::Quality, [long]85
        )

        $ms = New-Object System.IO.MemoryStream
        try {
            $bmp.Save($ms, $jpegCodec, $encParams)
            $baseBytes = $ms.ToArray()
        } finally {
            $ms.Dispose()
            $encParams.Dispose()
        }
    } finally {
        $bmp.Dispose()
    }

    if ($baseBytes.Length -lt 4 -or $baseBytes[0] -ne 0xFF -or $baseBytes[1] -ne 0xD8) {
        throw "Ảnh JPEG cơ sở không hợp lệ (thiếu SOI FF D8)."
    }
    if ($baseBytes.Length -gt $TargetBytes) {
        throw "Ảnh JPEG cơ sở ($($baseBytes.Length) bytes) lớn hơn kích thước mục tiêu ($TargetBytes bytes)."
    }

    # Chèn các phân đoạn JPEG COM chuẩn (FF FE <len_hi> <len_lo> <payload>) ngay sau SOI FF D8
    # để đạt chính xác dung lượng mục tiêu 2.097.152 bytes mà vẫn 100% chuẩn ITU-T T.81 / ImageIO.
    $padNeeded = $TargetBytes - $baseBytes.Length
    $outStream = New-Object System.IO.MemoryStream($TargetBytes)
    try {
        # SOI: FF D8
        $outStream.Write($baseBytes, 0, 2)

        $remaining = $padNeeded
        $maxSegTotal = 65537 # 2 bytes marker (FF FE) + 2 bytes length (0xFFFF = 65535) + 65533 payload bytes
        while ($remaining -gt 0) {
            if ($remaining -lt 4) {
                throw "Phần dư padding JPEG ($remaining bytes) nhỏ hơn 4 bytes."
            }
            $segTotal = if ($remaining -gt $maxSegTotal) {
                if (($remaining - $maxSegTotal) -lt 4) { $remaining - 4 } else { $maxSegTotal }
            } else {
                $remaining
            }
            $lenField = $segTotal - 2 # độ dài bao gồm 2 byte trường length
            $payloadLen = $segTotal - 4

            $outStream.WriteByte(0xFF)
            $outStream.WriteByte(0xFE)
            $outStream.WriteByte([byte](($lenField -shr 8) -band 0xFF))
            $outStream.WriteByte([byte]($lenField -band 0xFF))
            if ($payloadLen -gt 0) {
                $padChunk = New-Object byte[] $payloadLen
                for ($k = 0; $k -lt $payloadLen; $k++) { $padChunk[$k] = 0x51 } # 'Q' ASCII
                $outStream.Write($padChunk, 0, $payloadLen)
            }
            $remaining -= $segTotal
        }

        # Ghi phần còn lại của ảnh JPEG gốc (từ byte 2 tới hết EOI FF D9)
        $outStream.Write($baseBytes, 2, $baseBytes.Length - 2)
        $finalBytes = $outStream.ToArray()
    } finally {
        $outStream.Dispose()
    }

    if ($finalBytes.Length -ne $TargetBytes) {
        throw "Kích thước JPEG đầu ra ($($finalBytes.Length)) không khớp mục tiêu ($TargetBytes)."
    }

    # Xác minh giải mã ngược bằng System.Drawing.Image trước khi ghi ra đĩa
    $verifyMs = New-Object System.IO.MemoryStream(, $finalBytes)
    try {
        $img = [System.Drawing.Image]::FromStream($verifyMs)
        try {
            if ($img.Width -ne $width -or $img.Height -ne $height) {
                throw "Giải mã ảnh JPEG P2 sai kích thước ($($img.Width)x$($img.Height))."
            }
        } finally {
            $img.Dispose()
        }
    } finally {
        $verifyMs.Dispose()
    }

    [System.IO.File]::WriteAllBytes($FilePath, $finalBytes)
}

# ==============================================================================
# 2. Sinh dữ liệu sinh viên tổng hợp 100% không PII cho P3 (CSV & XLSX riêng biệt)
# ==============================================================================
$headers = @(
    "StudentID", "StudentName", "ClassId", "ClassStudentName",
    "DepartmentCode", "DepartmentName", "SpecializationCode", "IntakeNo",
    "Email", "BirthDay", "Genders", "StudyStatusID", "QnuEmail", "IDCard"
)

$surnames = @("Nguyễn", "Trần", "Lê", "Phạm", "Hoàng", "Huỳnh", "Phan", "Vũ", "Võ", "Đặng", "Bùi", "Đỗ", "Hồ", "Ngô", "Dương", "Lý")
$middles  = @("Văn", "Thị", "Minh", "Ngọc", "Quốc", "Thanh", "Phương", "Hữu", "Thu", "Anh")
$givens   = @("An", "Bình", "Cường", "Dũng", "Hà", "Hạnh", "Hiếu", "Khánh", "Lan", "Linh", "Long", "Mai", "Nam", "Nga", "Phúc", "Quân", "Thảo", "Trang", "Tuấn", "Vy")

function Build-P3Rows([int]$TotalRows, [string]$Tag, [string]$LeadPrefix, [string]$MainPrefix, [string]$IdCardPrefix) {
    $errorRowsCount = 10
    $validCount = $TotalRows - $errorRowsCount
    $rows = New-Object 'System.Collections.Generic.List[string[]]'

    $firstStudentId = ""
    for ($i = 1; $i -le $validCount; $i++) {
        # 100 dòng đầu có số 0 ở đầu MSSV (kiểm chứng NFR-QUAL-012 bảo toàn số 0 đầu)
        if ($i -le 100) {
            $sid = "{0}{1:D6}" -f $LeadPrefix, $i
        } else {
            $sid = "{0}{1:D6}" -f $MainPrefix, $i
        }
        if ($i -eq 1) { $firstStudentId = $sid }

        $sName = $surnames[($i - 1) % $surnames.Count]
        $mName = $middles[[int][Math]::Floor(($i - 1) / $surnames.Count) % $middles.Count]
        $gName = $givens[[int][Math]::Floor(($i - 1) / ($surnames.Count * $middles.Count)) % $givens.Count]
        $fullName = "$sName $mName $gName"

        $gender = if (($i % 2) -eq 0) { "Nữ" } else { "Nam" }
        $day = (($i - 1) % 28) + 1
        $month = (($i - 1) % 12) + 1
        $year = 2004 + ($i % 3)
        $birthDay = "{0:D2}/{1:D2}/{2:D4}" -f $day, $month, $year

        $personalEmail = "p3_{0}_{1}@synthetic.qnu.example" -f $Tag, $sid
        $qnuEmail = "p3_{0}_{1}@st.qnu.edu.vn" -f $Tag, $sid
        # CCCD 12 chữ số tổng hợp luôn bắt đầu bằng số 0
        $idCard = "{0}{1:D6}" -f $IdCardPrefix, $i

        $rows.Add([string[]]@(
            $sid, $fullName, $ClassId, $ClassCode,
            "", "", "", "47",
            $personalEmail, $birthDay, $gender, "1", $qnuEmail, $idCard
        ))
    }

    # 10 dòng lỗi kiểm soát (đồng nhất cả CSV & XLSX để JMeter assert chính xác errorCount == 10)
    $errBase = $validCount + 1
    # 1-2: Formula Injection (NFR-SEC-009 -> ROW_FORMULA_INJECTION_DETECTED)
    for ($e = 0; $e -lt 2; $e++) {
        $sid = "{0}{1:D6}" -f $MainPrefix, ($errBase + $e)
        $rows.Add([string[]]@(
            $sid, "=CMD|' /C calc'!A0", $ClassId, $ClassCode,
            "", "", "", "47",
            "p3_${Tag}_err${e}@synthetic.qnu.example", "01/05/2005", "Nam", "1",
            "p3_${Tag}_err${sid}@st.qnu.edu.vn", "${IdCardPrefix}90000${e}"
        ))
    }
    # 3-4: Sai định dạng MSSV (8 chữ số -> ROW_INVALID_STUDENT_ID_FORMAT)
    for ($e = 2; $e -lt 4; $e++) {
        $rows.Add([string[]]@(
            "4651050${e}", "Nguyễn Văn Lỗi Định Dạng", $ClassId, $ClassCode,
            "", "", "", "47",
            "p3_${Tag}_err${e}@synthetic.qnu.example", "02/05/2005", "Nữ", "1",
            "p3_${Tag}_errfmt${e}@st.qnu.edu.vn", "${IdCardPrefix}90000${e}"
        ))
    }
    # 5-6: Trùng MSSV trong cùng tệp (ROW_DUPLICATE_STUDENT_ID_IN_FILE)
    for ($e = 4; $e -lt 6; $e++) {
        $rows.Add([string[]]@(
            $firstStudentId, "Trần Thị Trùng Mã", $ClassId, $ClassCode,
            "", "", "", "47",
            "p3_${Tag}_err${e}@synthetic.qnu.example", "03/05/2005", "Nữ", "1",
            "p3_${Tag}_errdup${e}@st.qnu.edu.vn", "${IdCardPrefix}90000${e}"
        ))
    }
    # 7-8: Thiếu thông tin lớp (ROW_MISSING_CLASS_REFERENCE)
    for ($e = 6; $e -lt 8; $e++) {
        $sid = "{0}{1:D6}" -f $MainPrefix, ($errBase + $e)
        $rows.Add([string[]]@(
            $sid, "Lê Minh Thiếu Lớp", "", "",
            "", "", "", "47",
            "p3_${Tag}_err${e}@synthetic.qnu.example", "04/05/2005", "Nam", "1",
            "p3_${Tag}_errcls${sid}@st.qnu.edu.vn", "${IdCardPrefix}90000${e}"
        ))
    }
    # 9-10: Email cá nhân không hợp lệ (ROW_INVALID_EMAIL)
    for ($e = 8; $e -lt 10; $e++) {
        $sid = "{0}{1:D6}" -f $MainPrefix, ($errBase + $e)
        $rows.Add([string[]]@(
            $sid, "Phạm Ngọc Sai Email", $ClassId, $ClassCode,
            "", "", "", "47",
            "N/A", "05/05/2005", "Nữ", "1",
            "p3_${Tag}_errmail${sid}@st.qnu.edu.vn", "${IdCardPrefix}90000${e}"
        ))
    }

    return $rows
}

function Escape-CsvField([string]$Val) {
    if ($null -eq $Val) { return "" }
    if ($Val.Contains(",") -or $Val.Contains('"') -or $Val.Contains("`n") -or $Val.Contains("`r")) {
        return '"' + $Val.Replace('"', '""') + '"'
    }
    return $Val
}

function Write-P3Csv([string]$FilePath, [string[]]$Cols, $RowList) {
    $utf8Bom = New-Object System.Text.UTF8Encoding($true)
    $sw = New-Object System.IO.StreamWriter($FilePath, $false, $utf8Bom)
    try {
        $sw.WriteLine(($Cols | ForEach-Object { Escape-CsvField $_ }) -join ",")
        foreach ($r in $RowList) {
            $sw.WriteLine(($r | ForEach-Object { Escape-CsvField $_ }) -join ",")
        }
    } finally {
        $sw.Dispose()
    }
}

function Escape-XmlText([string]$Val) {
    if ([string]::IsNullOrEmpty($Val)) { return "" }
    return [System.Security.SecurityElement]::Escape($Val)
}

function Get-ExcelColName([int]$Index) {
    $name = ""
    $n = $Index + 1
    while ($n -gt 0) {
        $rem = ($n - 1) % 26
        $name = [char](65 + $rem) + $name
        $n = [int][Math]::Floor(($n - 1) / 26)
    }
    return $name
}

function Write-ZipTextEntry($Archive, [string]$EntryName, [string]$Text) {
    $entry = $Archive.CreateEntry($EntryName, [System.IO.Compression.CompressionLevel]::Fastest)
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $sw = New-Object System.IO.StreamWriter($entry.Open(), $utf8NoBom)
    try {
        $sw.Write($Text)
    } finally {
        $sw.Dispose()
    }
}

# Tạo tệp OOXML .xlsx thuần bằng System.IO.Compression (không cần Excel COM; Apache POI đọc inlineStr chuẩn STRING bảo toàn số 0 đầu)
function Write-P3Xlsx([string]$FilePath, [string[]]$Cols, $RowList) {
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem

    if (Test-Path $FilePath) { Remove-Item -Force $FilePath }

    $colLetters = @()
    for ($c = 0; $c -lt $Cols.Length; $c++) {
        $colLetters += Get-ExcelColName $c
    }

    $fs = [System.IO.File]::Open($FilePath, [System.IO.FileMode]::Create, [System.IO.FileAccess]::ReadWrite)
    try {
        $zip = New-Object System.IO.Compression.ZipArchive($fs, [System.IO.Compression.ZipArchiveMode]::Create, $false)
        try {
            Write-ZipTextEntry $zip "[Content_Types].xml" @'
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>
'@

            Write-ZipTextEntry $zip "_rels/.rels" @'
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>
'@

            Write-ZipTextEntry $zip "xl/workbook.xml" @'
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="Students" sheetId="1" r:id="rId1"/>
  </sheets>
</workbook>
'@

            Write-ZipTextEntry $zip "xl/_rels/workbook.xml.rels" @'
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>
'@

            Write-ZipTextEntry $zip "xl/styles.xml" @'
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
  <fills count="1"><fill><patternFill patternType="none"/></fill></fills>
  <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="2">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="49" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
  </cellXfs>
</styleSheet>
'@

            $sheetEntry = $zip.CreateEntry("xl/worksheets/sheet1.xml", [System.IO.Compression.CompressionLevel]::Fastest)
            $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
            $sw = New-Object System.IO.StreamWriter($sheetEntry.Open(), $utf8NoBom)
            try {
                $sw.Write('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>')
                $sw.Write('<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>')

                # Row 1: Headers
                $sw.Write('<row r="1">')
                for ($c = 0; $c -lt $Cols.Length; $c++) {
                    $cellRef = "$($colLetters[$c])1"
                    $val = Escape-XmlText $Cols[$c]
                    $sw.Write("<c r=`"$cellRef`" s=`"1`" t=`"inlineStr`"><is><t>$val</t></is></c>")
                }
                $sw.Write('</row>')

                # Rows 2..N+1: Data rows (dùng inlineStr s="1" định dạng Text '@' bảo toàn tuyệt đối số 0 đầu)
                $rowNum = 2
                foreach ($r in $RowList) {
                    $sb = New-Object System.Text.StringBuilder(512)
                    [void]$sb.Append("<row r=`"$rowNum`">")
                    for ($c = 0; $c -lt $r.Length; $c++) {
                        $cellVal = $r[$c]
                        if (-not [string]::IsNullOrEmpty($cellVal)) {
                            $cellRef = "$($colLetters[$c])$rowNum"
                            $esc = Escape-XmlText $cellVal
                            [void]$sb.Append("<c r=`"$cellRef`" s=`"1`" t=`"inlineStr`"><is><t>$esc</t></is></c>")
                        }
                    }
                    [void]$sb.Append('</row>')
                    $sw.Write($sb.ToString())
                    $rowNum++
                }

                $sw.Write('</sheetData></worksheet>')
            } finally {
                $sw.Dispose()
            }
        } finally {
            $zip.Dispose()
        }
    } finally {
        $fs.Dispose()
    }
}

$p2Path   = Join-Path $OutputDir "p2-evidence-2mb.jpg"
$p3Csv    = Join-Path $OutputDir ("p3-students-{0}.csv" -f $P3RowCount)
$p3Xlsx   = Join-Path $OutputDir ("p3-students-{0}.xlsx" -f $P3RowCount)

Write-Host "[FIXTURE] Đang sinh ảnh JPEG P2 ($P2SizeBytes bytes) -> $p2Path ..." -ForegroundColor Cyan
New-ValidP2Jpeg -FilePath $p2Path -TargetBytes $P2SizeBytes

Write-Host "[FIXTURE] Đang sinh tệp CSV P3 ($P3RowCount dòng, 0 PII thật) -> $p3Csv ..." -ForegroundColor Cyan
$csvRows = Build-P3Rows -TotalRows $P3RowCount -Tag "csv" -LeadPrefix "0599" -MainPrefix "5999" -IdCardPrefix "052206"
Write-P3Csv -FilePath $p3Csv -Cols $headers -RowList $csvRows

Write-Host "[FIXTURE] Đang sinh tệp XLSX P3 ($P3RowCount dòng, 0 PII thật) -> $p3Xlsx ..." -ForegroundColor Cyan
$xlsxRows = Build-P3Rows -TotalRows $P3RowCount -Tag "xlsx" -LeadPrefix "0598" -MainPrefix "5998" -IdCardPrefix "052207"
Write-P3Xlsx -FilePath $p3Xlsx -Cols $headers -RowList $xlsxRows

$p2Info = Get-Item $p2Path
$csvInfo = Get-Item $p3Csv
$xlsxInfo = Get-Item $p3Xlsx

Write-Host "[OK] Sinh fixture P2 & P3 hoàn tất:" -ForegroundColor Green
Write-Host ("  - P2 JPEG : {0} ({1:N0} bytes)" -f $p2Info.FullName, $p2Info.Length)
Write-Host ("  - P3 CSV  : {0} ({1:N0} bytes, total={2}, valid={3}, errors=10)" -f $csvInfo.FullName, $csvInfo.Length, $P3RowCount, ($P3RowCount - 10))
Write-Host ("  - P3 XLSX : {0} ({1:N0} bytes, total={2}, valid={3}, errors=10)" -f $xlsxInfo.FullName, $xlsxInfo.Length, $P3RowCount, ($P3RowCount - 10))
