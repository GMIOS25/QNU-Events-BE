# Bộ Dữ liệu Seed QA Sprint 2 (`>= 3.000` Sinh viên & `>= 30.000` Bản ghi Vận hành) & Danh mục Kịch bản Thử nghiệm

> **User Story:** `QE-85` (gộp `QE-27` — `[QA-Seed] Bộ Seed data 3.000 sinh viên + 30.000 bản ghi & kịch bản thử nghiệm`)  
> **Schema đích:** PostgreSQL 17 · Flyway `V1__sprint1_core_schema.sql` + `V2__sprint2_core_extensions.sql` (`24` bảng)  
> **Tệp thực thi:**  
> - [`scripts/seed-qa-dataset.sql`](../../scripts/seed-qa-dataset.sql) — Nạp dữ liệu tổng hợp idempotent (`0` PII thật)  
> - [`scripts/verify-qa-dataset.sql`](../../scripts/verify-qa-dataset.sql) — Kiểm định số lượng, đủ 5 vai trò & bất biến dữ liệu  
> - [`scripts/reset-qa-dataset.sql`](../../scripts/reset-qa-dataset.sql) — Dọn sạch dữ liệu QA an toàn theo thứ tự FK ngược (tôn trọng `trg_audit_logs_immutable`)  
> - [`scripts/load-qa-dataset.ps1`](../../scripts/load-qa-dataset.ps1) — Runner PowerShell 1-lệnh (Seed + Verify + Stub ảnh minh chứng + Đồng bộ `perf_students.csv`)

---

## 1. Chính sách Dữ liệu Tổng hợp & Không Rò rỉ PII (`REQ-001`, `TBD-SEC-03`, `R7`)

- **100% dữ liệu tổng hợp (Synthetic/Anonymized):** Không sao chép bất kỳ họ tên, MSSV, ngày sinh, email cá nhân, số CCCD hay địa chỉ thật nào từ thư mục nội bộ `student data/`.
- **Cấu trúc tổ chức QNU công khai:** Giữ nguyên cây tổ chức học thuật công khai của Trường Đại học Quy Nhơn (`000` Trường ĐH Quy Nhơn + `12` Khoa đào tạo, `26` ngành gồm 2 cặp cha-con `1051 → 105` và `1161 → 116`, `80` CTĐT K46–K49, `72` lớp QA + `2` lớp baseline `K49CNTT1`/`K49CNTT2` = `74` lớp). UUID 12 Khoa & 10 ngành chuẩn khớp với `docs/import-contract/samples/*.csv` để việc kiểm thử import `UPSERT` không phát sinh `ROW_DUPLICATE_UUID_CONFLICT`.
- **Thuộc tính sinh viên tổng hợp chống trùng dữ liệu thật:**
  - **Họ và tên:** Sinh tổ hợp từ 10 họ × 12 tên đệm kép × 25 tên gọi tiếng Việt có dấu Unicode NFC (`0/5.694` trùng khớp với danh sách thật).
  - **MSSV 10 chữ số (`student_code`):** Dạng `KK || '5' || MMM || SSSS` với hậu tố `SSSS` nằm trong dải **`6001..9350`** (`6001..9000` cho `qa_sv_0001..3000`, `9101..9152` cho BCS/biên, `9201..9250` cho `locked`, `9301..9350` cho `penal`; xác thực `0/6.335` trùng khớp MSSV thật, tách biệt `DemoDataSeeder` `4901040001..0003`, Bruno `4988...` và JMeter cũ `4999...`).
  - **Email QNU (`app_user.email`):** Theo công thức chuẩn `A-DATA-01`: `<ten-khong-dau><student_code>@st.qnu.edu.vn`.
  - **Email cá nhân (`student_profile.personal_email`):** Dùng miền dành riêng RFC 2606 `.test` (`qa.sv.0001@example.test`).
  - **CCCD (`student_profile.id_card`):** 12 chữ số giữ số `0` đầu với mã tỉnh giả định **`099`** (ngoài dải mã tỉnh thật `001..096` của Việt Nam).
  - **Mật khẩu (`password_hash`):** Tái sử dụng trực tiếp hash `BCrypt(12)` của tài khoản baseline `sv001` (`Demo@12345`, nạp từ `DemoDataSeeder` ở profile `dev`), không hardcode bí mật trong mã nguồn SQL (`R7`) và tạo 3.100+ tài khoản trong `< 2 giây`.

---

## 2. Quy ước Namespace UUID Tất định (`a200xxxx-...`)

Toàn bộ bản ghi do QA Seed sinh ra dùng tiền tố UUID cố định `a200xxxx-0000-4000-8000-...` giúp chạy lặp idempotent (`ON CONFLICT DO NOTHING`), không va chạm với `DemoDataSeeder` (`00000000-...`), Bruno (`10000000-...` / `20000000-...` / `30000000-...`) hay Selenium, và dọn sạch chính xác qua `reset-qa-dataset.sql`:

| Tiền tố UUID | Bảng đích | Vai trò / Ý nghĩa |
|---|---|---|
| `a2000100-...` | `org_department` | Đơn vị gốc `000` (12 khoa dùng UUID công khai chuẩn `department-valid-sample.csv`) |
| `a2000200-...` | `org_specialization` | 15 ngành/chuyên ngành bổ sung (11 ngành dùng UUID công khai chuẩn `specialization-valid-sample.csv`) |
| `a2000300-...` | `intake_program` | `80` CTĐT K46–K49 (`code` tiền tố `QA_...`) |
| `a2000400-...` | `org_class` | `72` lớp QA (`QA_K46_105_A` .. `QA_K49_223_A`, phủ 12 khoa × 4 khóa) |
| `a2000500-...` | `app_user` | `25` tài khoản 5 vai trò chuyên biệt & biên (`qa_admin01`, `qa_owner01..05`, `qa_cvht01..05`, `bcs01`, `qa_bcs01..10`, `qa_bcs_only01`, `qa_sv_noclass01`, `qa_sv_dual01`) |
| `a2000600-...` | `app_user` | `3.000` sinh viên `ACTIVE` không bị chế tài (`qa_sv_0001` .. `qa_sv_3000`) |
| `a2000601-...` | `app_user` | `50` sinh viên `LOCKED` (`qa_sv_locked_001` .. `qa_sv_locked_050`) |
| `a2000602-...` | `app_user` | `50` sinh viên `ACTIVE` đang bị chế tài No-show (`qa_sv_penal_001` .. `qa_sv_penal_050`) |
| `a2000700-...` | `advisor_class_assignment` | `75` phân công CVHT (`cvht01` + `qa_cvht01..05`) |
| `a2000800-...` | `bcs_class_assignment` | `75` phân công BCS (`bcs01` + `qa_bcs_only01` + `qa_bcs01..10`) |
| `a2001000-...` | `events` | `45` sự kiện kịch bản (`0001` .. `0045`) |
| `a2001100-...` | `event_pools` | `81` pool hạn mức đa tầng (`LOP`, `KHOA`, `KHOI`, `ALL`) |
| `a2002000-...` / `a2002001-...` | `registrations` | `14.710` đăng ký (`REGISTERED`, `WAITING_LIST`, `CANCELLED`, `NO_SHOW`) |
| `a2003000-...` / `a2003001-...` | `attendances` | `7.160` điểm danh (`ACCEPTED`, `PENDING`, `REJECTED` + 20 `SUPERSEDED_BY_ACCEPTED`) |
| `a2004000..4002-...` | `attendance_attempts` | `8.640` lượt thử (`7.140` `ACCEPTED`, `1.200` `REJECTED` thường & `300` khóa 3 lần thử cho 100 SV) |
| `a2005000-...` | `attendance_evidences` | `2.065` hồ sơ minh chứng ảnh (`1.542` tự nộp & `523` `is_proxy = true`) |
| `a2006000..6005-...` | `appeals` | `450` đơn khiếu nại (`340` Vòng 1 `CVHT`, `60` Vòng 2 `EVENT_OWNER`, `50` `NO_SHOW_WAIVER`) |
| `a2007000..7002-...` | `student_restrictions` | `250` chế tài No-show (50 đang khóa, 20 tạm dừng, 30 đã gỡ, 150 đã hết hạn) |
| `a2008000-...` | `notifications` | `3.500` thông báo in-app đủ 4 loại `NotificationOutboxHandler` |
| `a2008500-...` | `outbox_events` | `500` sự kiện outbox trạng thái `PROCESSED` (không để `PENDING` tránh `OutboxPoller` nhân bản) |
| `a2009000-...` | `audit_logs` | `2.000` bản ghi nhật ký bất biến (`actor_id = NULL` hoặc baseline `admin01`/`owner01`, **không** tham chiếu `qa_*`) |

---

## 3. Phân bổ Số lượng Bản ghi (`>= 3.000` SV & `>= 30.000` Bản ghi Vận hành)

### 3.1. Dữ liệu Nền (Master Data & Người dùng)

| Bảng | Số dòng QA Seed | Baseline `DemoDataSeeder` | Tổng trong DB | Ghi chú |
|---|---:|---:|---:|---|
| `org_department` | 13 | 0 | **13** | Root `000` + 12 khoa học thuật |
| `org_specialization` | 26 | 0 | **26** | 24 ngành gốc + 2 chuyên ngành con (`1051 → 105`, `1161 → 116`) |
| `intake_program` | 80 | 0 | **80** | 20 ngành lõi × 4 khóa K46–K49 |
| `org_class` | 72 | 2 (`K49CNTT1`, `K49CNTT2`) | **74** | Phủ đều 12 khoa × 4 khóa |
| `app_user` (có role `STUDENT`) | **3.113** | 3 (`sv001..sv003`) | **3.116** | `3.000` active + `50` locked + `50` penalized + `11` BCS + `2` biên |
| `app_user` (Staff / Pure role) | 12 | 4 (`owner01..02`, `admin01`, `cvht01`) | **16** | `qa_admin01`, `qa_owner01..05`, `qa_cvht01..05`, `qa_bcs_only01` |
| `student_profile` | 3.113 | 0 | **3.113** | Hồ sơ mở rộng (ngày sinh, giới tính, CCCD `099...`, email `.test`) |
| `bcs_class_assignment` | 75 | 0 | **75** | Phủ 100% 74 lớp + `qa_bcs_only01` trên `K49CNTT1` |
| `advisor_class_assignment` | 75 | 0 | **75** | `cvht01` (`K49CNTT1`, `K49CNTT2`, `QA_K49_105_A`) + `qa_cvht01..05` phủ 72 lớp |

### 3.2. Dữ liệu Vận hành (Operational Records — Mục tiêu `>= 30.000`)

| Bảng vận hành | Số dòng QA Seed (xác thực PG17) | Nội dung & Trạng thái bao phủ |
|---|---:|---|
| `events` | **45** | `38` `PUBLISHED` (`10` Past + `8` Recent + `8` Live + `8` Upcoming + `2` Cutoff `<12h` + `1` P1 + `1` P2) + `4` `DRAFT` + `3` `CANCELLED` |
| `event_audience` | **2.562** | Toàn trường (`74` lớp) và tập lớp phân nhóm trên `45` sự kiện |
| `event_pools` | **81** | `LOP` (mandatory/no-overflow), `KHOA` (overflow), `KHOI`, `ALL`, `reserved_until` (active & expired) |
| `registrations` | **14.710** | `12.360` `REGISTERED`, `120` `WAITING_LIST` (FIFO `wait_order`), `1.180` `CANCELLED`, `1.050` `NO_SHOW` |
| `attendances` | **7.160** | `6.430` `ACCEPTED`, `490` `PENDING`, `240` `REJECTED` (`3.080` `DYNAMIC_QR`, `1.895` `GPS`, `1.542` `EVIDENCE`, `523` `PROXY_EVIDENCE`, `75` `OFFLINE_QR`, `45` `OFFLINE_GPS`; có `suspicious_flag=true`, `is_offline_late_sync=true` & `20` `SUPERSEDED_BY_ACCEPTED`) |
| `attendance_attempts` | **8.640** | `7.140` `ACCEPTED` + `1.500` `REJECTED` (gồm `1.200` lỗi thường + `300` khóa đủ 3 lần thử `counted=true` cho 100 SV) |
| `attendance_evidences` | **2.065** | `1.542` tự nộp & `523` nộp hộ (`is_proxy=true`); `1.335` `ACCEPTED`, `490` `PENDING`, `240` `REJECTED` (gồm `20` `SUPERSEDED_BY_ACCEPTED`) |
| `appeals` | **450** | `340` Vòng 1 `CVHT` (`120` `PENDING` / `100` `ACCEPTED` / `100` `REJECTED` / `20` `EXPIRED`) + `60` Vòng 2 `EVENT_OWNER` (`30`/`15`/`15`) + `50` `NO_SHOW_WAIVER` (`20`/`15`/`15`) |
| `student_restrictions` | **250** | `50` active ban (`+7d`) + `20` paused by appeal + `30` lifted + `150` expired |
| `notifications` | **3.500** | Đủ 4 loại `NOTIFY_EVENT_CANCELLED`, `NOTIFY_WAITLIST_PROMOTED`, `NOTIFY_APPEAL_DECIDED`, `NOTIFY_NO_SHOW_RESTRICTED` |
| `outbox_events` | **500** | `500` `PROCESSED` (an toàn với `OutboxPoller`) |
| `audit_logs` | **2.000** | Append-only; `actor_id = NULL` (`SYSTEM`) hoặc baseline `admin01`/`owner01` |
| **TỔNG BẢN GHI VẬN HÀNH** | **41.963** | **Vượt ngưỡng `>= 30.000` (ngay cả khi không tính `audit_logs` & `event_audience` vẫn đạt `37.401`)** |

---

## 4. Danh mục Tài khoản Đủ 5 Vai trò & Phân công Lớp (`REQ-003`)

Tất cả tài khoản đều dùng chung mật khẩu dev **`Demo@12345`** (đồng bộ `app.seed.demo-password` của `DemoDataSeeder`).

| Nhóm / `login_id` | Vai trò (`user_role`) | Trạng thái | Lớp / Phân công (`bcs`/`advisor_class_assignment`) | Mục đích thử nghiệm |
|---|---|---|---|---|
| `admin01` *(Baseline)* | `SYSTEM_ADMIN` | `ACTIVE` | Toàn hệ thống | Bảo toàn từ `DemoDataSeeder` cho Bruno/Selenium/JMeter |
| `qa_admin01` | `SYSTEM_ADMIN` | `ACTIVE` | Toàn hệ thống | Tài khoản Admin QA chuyên dụng (`/admin/assignments`, `/admin/imports`) |
| `owner01`, `owner02` *(Baseline)* | `EVENT_OWNER` | `ACTIVE` | Toàn hệ thống | Bảo toàn sạch (không gắn 45 sự kiện QA để không nhiễu phân trang test Sprint 1) |
| `qa_owner01` .. `qa_owner05` | `EVENT_OWNER` | `ACTIVE` | `unit_id` = 5 khoa (`105`, `116`, `201`, `202`, `115`) | Sở hữu 45 sự kiện QA & hàng chờ phúc khảo `/owner/appeals` (Vòng 2 + `NO_SHOW_WAIVER`) |
| `cvht01` *(Baseline + QA Assignment)* | `CVHT` | `ACTIVE` | **`advisor_class_assignment`:** `K49CNTT1`, `K49CNTT2`, `QA_K49_105_A` | Sẵn sàng mở `/advisor/appeals` duyệt khiếu nại Vòng 1 ngay không cần gán tay |
| `qa_cvht01` .. `qa_cvht05` | `CVHT` | `ACTIVE` | **`advisor_class_assignment`:** chia đều toàn bộ 72 lớp QA | Kiểm thử hàng chờ CVHT đa khoa & cô lập dữ liệu ngoài lớp (`404`) |
| `bcs01` | `STUDENT`, `CLASS_REPRESENTATIVE` *(Đa vai trò)* | `ACTIVE` | Lớp `K49CNTT1`; **`bcs_class_assignment`:** `K49CNTT1`, `K49CNTT2` | Vừa đăng ký/nộp hộ như SV vừa duyệt minh chứng `/review` cho `K49CNTT1` & `K49CNTT2` |
| `qa_bcs01` .. `qa_bcs10` | `STUDENT`, `CLASS_REPRESENTATIVE` *(Đa vai trò)* | `ACTIVE` | **`bcs_class_assignment`:** chia đều toàn bộ 72 lớp QA | Duyệt minh chứng & nộp hộ đa lớp |
| `qa_bcs_only01` | **`CLASS_REPRESENTATIVE`** *(Thuần 1 vai trò — KHÔNG có `STUDENT`)* | `ACTIVE` | **`bcs_class_assignment`:** `K49CNTT1` | Kiểm thử phủ định RBAC (`REQ-003`): `/review` `200`, `GET /events` rỗng `[]`, `GET /me/history` `403` |
| `sv001` .. `sv003` *(Baseline)* | `STUDENT` | `ACTIVE` | `K49CNTT1` (`sv001`, `sv002`), `K49CNTT2` (`sv003`) | Bảo toàn sạch cho test Sprint 1/2 Bruno & Selenium |
| `qa_sv_0001` .. `qa_sv_0300` | `STUDENT` | `ACTIVE` | `K49CNTT1` (`00000000-0000-0000-0000-000000000001`) | 300 SV đầu của `perf_students.csv` — khớp trực tiếp sự kiện JMeter `K49CNTT1` |
| `qa_sv_0301` .. `qa_sv_0400` | `STUDENT` | `ACTIVE` | `K49CNTT2` (`00000000-0000-0000-0000-000000000002`) | Kiểm thử phân lập lớp & pool `LOP K49CNTT2` |
| `qa_sv_0401` .. `qa_sv_3000` | `STUDENT` | `ACTIVE` | Chia đều 72 lớp QA (12 khoa × K46–K49) | Kiểm thử pool `KHOA`/`KHOI`/`ALL`, tải P1 3.000 SV |
| `qa_sv_locked_001` .. `050` | `STUDENT` | `LOCKED` | 72 lớp QA | Kiểm thử chặn đăng nhập tài khoản bị khóa (`403 FORBIDDEN` đúng mật khẩu, `401` sai mật khẩu) |
| `qa_sv_penal_001` .. `050` | `STUDENT` | `ACTIVE` + Ban 7 ngày | `001..010` ở `K49CNTT1`, `011..050` ở QA classes | Kiểm thử chặn đăng ký `403 STUDENT_PENALIZED` |
| `qa_sv_noclass01` | `STUDENT` | `ACTIVE` | `class_id = NULL` | Kiểm thử SV chưa phân lớp (`GET /events` rỗng, `POST /registrations` `403 NOT_IN_AUDIENCE`) |
| `qa_sv_dual01` | `STUDENT`, `EVENT_OWNER` | `ACTIVE` | `K49CNTT1` | Kiểm thử `QE-102` đa vai trò `GET /events?as=OWNER|STUDENT` |

---

## 5. Danh mục Kịch bản Thử nghiệm Theo ID Sự kiện (`a2001000-...`)

| Nhóm Sự kiện (`a2001000-0000-4000-8000-...`) | Trạng thái & Phương thức | Kịch bản kiểm thử trọng tâm |
|---|---|---|
| `...0001` .. `...0010` (`[QA-PAST-01..10]`) | `PUBLISHED` đã kết thúc (`noshow_processed=true`), `DYNAMIC_QR` / `GPS` / `EVIDENCE` | Lọc `/me/history` theo năm học `2025-2026` (HK1/HK2) & `2026-2027`, GPS `suspicious_flag=true`, `OFFLINE_QR`/`OFFLINE_GPS` late-sync, chế tài hết hạn/đã gỡ, khiếu nại `EXPIRED` |
| `...0011` .. `...0018` (`[QA-RECENT-11..18]`) | `PUBLISHED` vừa kết thúc (còn hạn khiếu nại 5 ngày; `0016..0018` hạn minh chứng `+18h`; `0017..0018` chốt No-show `-4h`) | Hàng chờ BCS `/review` (`PENDING` tự nộp & nộp hộ `is_proxy`), hàng chờ CVHT `/advisor/appeals` (Vòng 1 `PENDING`), hàng chờ Owner `/owner/appeals` (Vòng 2 `PENDING` + `NO_SHOW_WAIVER` `PENDING` có chế tài đang `paused`), 20 bản ghi `SUPERSEDED_BY_ACCEPTED` trên `...0011` |
| `...0019` .. `...0026` (`[QA-LIVE-19..26]`) | `PUBLISHED` đang mở điểm danh (`...0019..0021` QR, `...0022..0024` GPS tâm QNU `13.7588, 109.2185` bán kính `50m/100m/150m`, `...0025` `attendance_manual_state=CLOSED`, `...0026` `registration_closed_early=true`) | Điểm danh QR sống, GPS trong/ngoài bán kính, tải ảnh minh chứng & nộp hộ, 100 SV đã khóa 3 lần thử (`ATTEMPT_LIMIT_REACHED`) trên `...0019..0022`, kiểm thử đóng đăng ký sớm & đóng điểm danh tay |
| `...0027` .. `...0028` (`[QA-UPCOMING-27..28]`) | `PUBLISHED` sắp tới (`> 48h`), Full 4 Pool (`used == capacity`) + 40 `WAITING_LIST` FIFO | Kiểm thử hủy đăng ký `> 12h` hoàn suất đúng pool & tự động đôn FIFO `wait_order = 1`, đăng ký mới rơi vào `WAITING_LIST` |
| `...0029` .. `...0034` (`[QA-UPCOMING-29..34]`) | `PUBLISHED` sắp tới (`> 48h`), Pool còn chỗ (`...0029` `reserved_until = +2d`, `...0030` `reserved_until = -1d`) | Kiểm thử phân bổ suất đa tầng (`LOP` → `KHOA` → `ALL`), pool giữ chỗ còn hạn/hết hạn |
| `...0035` .. `...0036` (`[QA-CUTOFF-35..36]`) | `PUBLISHED` bắt đầu sau `6h` (`< 12h` cutoff), có `REGISTERED` (`qa_sv_0051..0080`) và `WAITING_LIST` (`qa_sv_0081..0090`) | Kiểm thử chặn hủy `409 CANCELLATION_CUTOFF_PASSED` với `REGISTERED` và miễn giới hạn 12h cho `WAITING_LIST` |
| `...0037` .. `...0040` (`[QA-DRAFT-37..40]`) | `DRAFT` (`0037` chưa preview, `0038` đã preview, `0039` GPS thiếu tọa độ, `0040` có `event_pools`) | Sửa bản nháp, `409 PREVIEW_REQUIRED`, `409 GPS_NOT_CONFIGURED`, công bố & `DELETE /events/{id}` |
| `...0041` .. `...0043` (`[QA-CANCELLED-41..43]`) | `CANCELLED` (có `cancel_reason`, `cancelled_at`) | Ẩn với sinh viên (`404`), hiển thị lý do hủy với Owner, thông báo `NOTIFY_EVENT_CANCELLED` |
| `...0044` (`[QA-P1-SCALE]`) | `PUBLISHED` `DYNAMIC_QR`, mở điểm danh, `quota_total = 3600`, `3.000` SV `qa_sv_0001..3000` đã `REGISTERED` | Kịch bản tải tập trung P1 3.000 SV toàn trường (`74` lớp, 5 pool) |
| `...0045` (`[QA-P2-EVIDENCE]`) | `PUBLISHED` `EVIDENCE`, mở điểm danh + hạn minh chứng `+30h`, `200` SV `qa_sv_0001..0200` đã `REGISTERED` | Kịch bản tải upload ảnh minh chứng P2 (`20 × 2 MB`) |

---

## 6. Stub Ảnh Minh chứng (`APP_STORAGE_EVIDENCE_DIR`) & Đồng bộ `perf_students.csv` (`REQ-005`)

### 6.1. Ánh xạ Tệp Stub Ảnh Minh chứng
`EvidenceFileService` đọc tệp thực trên đĩa từ `APP_STORAGE_EVIDENCE_DIR` (mặc định `./data/evidence`) với kiểm tra tên tệp phẳng `^[a-zA-Z0-9._-]+$`. Toàn bộ `2.065` dòng `attendance_evidences` của QA Seed tham chiếu tới 4 tệp stub ảnh thật hợp lệ (giải mã được bằng `ImageIO` và trình duyệt `naturalWidth > 0`):

| `storage_key` | `mime_type` | `file_size_bytes` | Magic Bytes | Sử dụng cho |
|---|---|---:|---|---|
| `qa-stub-evidence-01.jpg` | `image/jpeg` | `714` | `FF D8 FF E0` | Minh chứng tự nộp (lẻ) |
| `qa-stub-evidence-02.jpg` | `image/jpeg` | `714` | `FF D8 FF E0` | Minh chứng tự nộp (chẵn) |
| `qa-stub-evidence-03.png` | `image/png` | `125` | `89 50 4E 47 0D 0A 1A 0A` | Minh chứng tự nộp PNG (`rn % 3 = 0`) |
| `qa-stub-proxy-01.jpg` | `image/jpeg` | `714` | `FF D8 FF E0` | Minh chứng nộp hộ (`is_proxy = true`) |

`scripts/load-qa-dataset.ps1` tự động truy vấn `SELECT DISTINCT storage_key, mime_type FROM attendance_evidences WHERE id::text LIKE 'a2005000-%'` và ghi đủ tệp stub tương ứng vào `./data/evidence` để `GET /api/v1/review/evidences/{id}/file` trả `200 OK` kèm `Cache-Control: private, no-store` ngay lập tức.

### 6.2. Hợp đồng Nguồn Sinh viên Duy nhất cho JMeter (`perf_students.csv`)
`scripts/load-qa-dataset.ps1` tự động xuất chính xác **3.000** sinh viên `ACTIVE` không chế tài (`qa_sv_0001..qa_sv_3000`) ra `src/test/AutomationTest/JMeterTest/data/perf_students.csv` với định dạng `loginId,password,classId`:
- 300 dòng đầu (`qa_sv_0001..qa_sv_0300`) thuộc lớp `K49CNTT1` (`00000000-0000-0000-0000-000000000001`) nên mọi kịch bản JMeter tạo sự kiện `K49CNTT1` tới 300 VU chạy đạt 0 lỗi `403 NOT_IN_AUDIENCE`.
- 2.700 dòng kế tiếp (`qa_sv_0301..qa_sv_3000`) phủ `K49CNTT2` và 72 lớp QA cho tải toàn trường `QE-46`.

---

## 7. Kiểm định Bất biến (`verify-qa-dataset.sql`) & An toàn Reset (`reset-qa-dataset.sql`)

`scripts/verify-qa-dataset.sql` sẽ dừng bằng `RAISE EXCEPTION` (mã thoát khác `0`) nếu bất kỳ điều kiện nào dưới đây thất bại:
1. Danh mục: `org_department >= 13`, `org_specialization >= 20` (có quan hệ cha-con), `intake_program >= 40`, `org_class >= 60`.
2. Khối lượng: `>= 3.000` SV tổng hợp (`>= 3.000` active `qa_sv_*`, `>= 50` `LOCKED`, `>= 50` active `student_restrictions`), `>= 30.000` bản ghi vận hành.
3. Vai trò & Baseline: đủ 5 vai trò `ACTIVE`, `bcs01` có đủ `['STUDENT','CLASS_REPRESENTATIVE']` + `bcs_class_assignment`, `qa_bcs_only01` chỉ có `CLASS_REPRESENTATIVE`, `cvht01` có `advisor_class_assignment`, đủ 7 tài khoản & 2 lớp `DemoDataSeeder`.
4. Bất biến dữ liệu (`0` vi phạm):
   - `INV-REG-01`: `events.registered_count == COUNT(REGISTERED)` và `<= quota_total`.
   - `INV-POOL-01` & `INV-POOL-02`: `event_pools.used == COUNT(REGISTERED trong pool)`, `0 <= used <= capacity`, `SUM(capacity) <= quota_total`.
   - `INV-REG-02` & `INV-ATT-01`: `0` đăng ký kích hoạt trùng, `0` điểm danh `ACCEPTED` trùng.
   - `INV-EVD-01`: `0 < file_size_bytes < 5.242.880` và `storage_key ~ '^[a-zA-Z0-9._-]+$'`.
   - `INV-APP-01`: Vòng 1 thường → `CVHT`; Vòng 2 hoặc `NO_SHOW_WAIVER` → `EVENT_OWNER`; Vòng 2 có `parent_appeal_id`.
   - `INV-AUD-01` & `INV-OUT-01`: `audit_logs` QA không tham chiếu `actor_id` `a200*` (tránh kẹt FK khi reset); `outbox_events` QA không bỏ lại `PENDING`.

**Quy tắc an toàn `reset-qa-dataset.sql`:**
- Xóa theo đúng thứ tự FK ngược qua toàn bộ bảng V1+V2 (`notifications` → `outbox_events` → `student_restrictions` → `appeals` → `attendance_evidences` → `attendance_attempts` → `attendances` → `registrations` → `event_pools` → `event_audience` → `events` → `bcs/advisor_class_assignment` → `credential_tokens`/`auth_session`/`student_profile` → `user_role` → `app_user` → danh mục QA).
- **Tuyệt đối không `UPDATE`/`DELETE` bảng `audit_logs`** (tôn trọng trigger `trg_audit_logs_immutable`), và bảo vệ `DELETE FROM app_user` bằng điều kiện `AND id NOT IN (SELECT actor_id FROM audit_logs WHERE actor_id IS NOT NULL)`.

---

## 8. Hướng dẫn Chạy Nhanh (Load / Verify / Idempotency / Reset)

Yêu cầu trước khi chạy: Docker PostgreSQL 17 đang hoạt động (`docker compose up -d`) và Backend profile `dev` đã khởi động ít nhất 1 lần để Flyway (`V1` + `V2`) và `DemoDataSeeder` hoàn tất.

```powershell
cd D:\QNU-EVENT\QNU-Events-BE

# 1. Nạp đầy đủ Seed QA + Kiểm định + Tạo stub ảnh + Xuất perf_students.csv (3.000 SV)
.\scripts\load-qa-dataset.ps1

# 2. Chỉ chạy kiểm định DB, stub ảnh và perf_students.csv (không ghi dữ liệu)
.\scripts\load-qa-dataset.ps1 -VerifyOnly

# 3. Kiểm chứng Idempotency (chạy lại lần 2 liên tiếp phải PASS 0 lỗi, số dòng không đổi)
.\scripts\load-qa-dataset.ps1

# 4. Dọn sạch dữ liệu QA rồi nạp lại từ đầu (giữ nguyên DemoDataSeeder)
.\scripts\load-qa-dataset.ps1 -Reset

# 5. Chỉ dọn sạch dữ liệu QA (không nạp lại)
.\scripts\load-qa-dataset.ps1 -ResetOnly
```

Hoặc chạy trực tiếp từng tệp SQL qua `psql`:

```powershell
docker compose exec -T -e PGCLIENTENCODING=UTF8 postgres psql -v ON_ERROR_STOP=1 -U qnu_events -d qnu_events < scripts\seed-qa-dataset.sql
docker compose exec -T -e PGCLIENTENCODING=UTF8 postgres psql -v ON_ERROR_STOP=1 -U qnu_events -d qnu_events < scripts\verify-qa-dataset.sql
docker compose exec -T -e PGCLIENTENCODING=UTF8 postgres psql -v ON_ERROR_STOP=1 -U qnu_events -d qnu_events < scripts\reset-qa-dataset.sql
```
