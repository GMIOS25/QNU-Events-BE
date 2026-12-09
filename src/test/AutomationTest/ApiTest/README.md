# QNU-Events API Automation Test Suite (Bruno Collection — Sprint 1 + Sprint 2, 55/55 Live Endpoints)

Bộ kiểm thử API tự động viết bằng **Bruno** (`.bru` — Git-native API client & CLI `@usebruno/cli`), phủ **100% (55 / 55)** endpoint REST đang hoạt động của `QNU-Events-BE` (khớp tuyệt đối với `RoleMatrixTest.java`) cho cả Sprint 1 (`01`–`07`) và Sprint 2 (`08`–`14`).

---

## 1. Cấu trúc Thư mục (14 Nhóm · 500 Requests)

```text
src/test/AutomationTest/ApiTest/
├── bruno.json                                  # Cấu hình Bruno Collection (ignore scripts/, fixtures/)
├── collection.bru                              # Pre-request động (ISO-8601 UTC, soon/far/active windows, freshIdemKey, runSuffix)
├── environments/
│   └── local.bru                               # Biến môi trường dev, tài khoản bruno_*, UUID cố định & vars:secret
├── fixtures/                                   # Tệp synthetic 0-PII (valid-evidence.jpg/png, invalid-evidence.txt, CSV import)
├── 01-Auth/                                    # 52 req — 4.1 Auth, JWT HS256, Brute-Force Lockout (QE-30), Logout, RBAC, CORS
├── 02-Events-Management/                       # 60 req — 4.2 CRUD Sự kiện, BVA 255 ký tự, Locking, Preview-Publish, QE-102 Edit
├── 03-Event-List/                              # 39 req — 4.3 Danh sách theo role/lớp, DISTINCT đa lớp, Tìm kiếm, Phân trang, DELETE 409
├── 04-Registration/                            # 40 req — 4.4 Đăng ký giữ suất, Idempotent, WAITING_LIST FIFO (QE-39), Anti-IDOR
├── 05-Dynamic-QR-Attendance/                   # 87 req — 4.5 Dynamic QR HMAC, Grace Period, Expired, 9 Malformed, Limit 3, Replay
├── 06-History/                                 # 42 req — 4.6 Lịch sử DTO, @JsonInclude, Sort/Tie-breaker, Lọc QE-72, IDOR
├── 07-DB-Fixture-Cases/                        # 30 req — Ca biên DB V1+V2 (LOCKED A-AUTH-03, SESSION_EXPIRED, Pure BCS, QE-58 History)
├── 08-Sprint2-Auth-Notifications-Categories/   # 18 req — QE-30/36 refresh & logout-all, QE-12 activity-categories, QE-101 notifications
├── 09-Sprint2-Event-Lifecycle-Pools/           # 25 req — QE-12 pools & metadata, QE-102 PUBLISHED edit/DELETE DRAFT/?as=, QE-32 state/cancel
├── 10-Sprint2-Registration-Waitlist-Cancel/    # 17 req — QE-39 Idempotency/Waitlist, QE-40 DELETE registrations/me >12h promote & <12h cutoff
├── 11-Sprint2-Attendance-GPS-Evidence-Proxy/   # 27 req — QE-55 GPS radius/3-attempt/no-leak, QE-42 Evidence JPEG/magic bytes, QE-19 Proxy, QE-98 /attendance/me, QE-32 in-window state
├── 12-Sprint2-Evidence-Review-And-File/        # 16 req — QE-43 BCS review queue/approve/reject/409, QE-24/161 secure file proxy no-store, QE-58 history
├── 13-Sprint2-Appeals-2Round-Review/           # 20 req — QE-59/60 R1 CVHT -> R2 escalate Owner, NO_SHOW_WAIVER direct Owner, CVHT file access
├── 14-Sprint2-Admin-Assignments-Imports/       # 27 req — QE-103 BCS/CVHT class assignments, QE-104/62 5 templates + 5 imports + Formula Injection + 4xx/415
└── scripts/
    ├── prepare-bruno-data.sql                  # Nạp fixture DB V1+V2 idempotent (tương thích chạy trên nền Seed 3.000 SV)
    ├── cleanup-bruno-data.sql                  # Dọn sạch [BRU-*], bruno_* & catalog/SV synthetic (không đụng audit_logs hay qa_*)
    └── run-bruno.ps1                           # Runner 1-click PowerShell xuất báo cáo HTML/JUnit/JSON
```

---

## 2. Hướng dẫn Thực thi

### Tiền điều kiện
1. **PostgreSQL 17** đang chạy (`docker compose up -d` tại `QNU-Events-BE`).
2. **Backend** đang chạy ở profile `dev` (`http://localhost:8080`):
   ```powershell
   .\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=dev
   ```

### Chạy 1-click bằng PowerShell (`scripts/run-bruno.ps1`)
```powershell
cd d:\QNU-EVENT\QNU-Events-BE\src\test\AutomationTest\ApiTest\scripts

# 1. Chạy FULL 100% (nạp fixture V1+V2 -> chạy đủ 01 -> 14 phủ 55/55 endpoint -> dọn dẹp)
.\run-bruno.ps1 -Mode full -CleanupDb

# 2. Chạy CORE (không cần nạp SQL fixture, tự động loại tag db-fixture)
.\run-bruno.ps1 -Mode core

# 3. Chạy nhanh Sprint 2 (01-Auth + 08 -> 14 với DB fixture)
.\run-bruno.ps1 -Mode sprint2 -CleanupDb

# 4. Chạy riêng một thư mục cụ thể (tự động kèm 01-Auth)
.\run-bruno.ps1 -Folder 14-Sprint2-Admin-Assignments-Imports
```

---

## 3. Ma trận Phủ 55 / 55 Endpoint Thật (`RoleMatrixTest.java`)

| Nhóm Endpoint | Số lượng | Endpoint đã phủ | Thư mục Bruno |
|---|---:|---|---|
| **Auth & Session** (`QE-64`, `QE-30`, `QE-36`) | 5 | `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout`, `POST /auth/logout-all`, `GET /auth/me` | `01`, `07`, `08` |
| **Categories & Notifications** (`QE-12`, `QE-101`) | 4 | `GET /activity-categories`, `GET /me/notifications`, `PATCH /me/notifications/{id}/read`, `PATCH /me/notifications/read-all` | `08` |
| **Events & Classes** (`QE-65`, `QE-31`, `QE-12`, `QE-32`, `QE-102`) | 11 | `GET/POST /events`, `GET/PUT/DELETE /events/{id}`, `GET /preview`, `POST /publish`, `PATCH /state`, `POST /cancel`, `GET /qr`, `GET /classes` | `02`, `03`, `05`, `07`, `09`, `11` |
| **Registrations** (`QE-71`, `QE-39`, `QE-40`) | 3 | `POST /events/{id}/registrations`, `GET/DELETE /events/{id}/registrations/me` | `04`, `07`, `09`, `10` |
| **Attendance & History** (`QE-56`, `QE-54`, `QE-55`, `QE-42`, `QE-19`, `QE-98`, `QE-58`) | 6 | `POST /attendance/{qr\|gps\|evidence\|proxy}`, `GET /attendance/me`, `GET /me/history` | `05`, `06`, `07`, `11`, `12` |
| **Evidence Review & File Proxy** (`QE-43`, `QE-24`, `QE-161`) | 4 | `GET /review/evidences`, `POST /review/evidences/{id}/{approve\|reject}`, `GET /review/evidences/{id}/file` | `12`, `13` |
| **Two-Round Appeals** (`QE-59`, `QE-60`, `QE-155`, `QE-158`) | 7 | `POST /events/{id}/appeals`, `POST /appeals/{id}/escalate`, `GET /me/appeals`, `GET/POST /advisor/appeals[/{id}/decide]`, `GET/POST /owner/appeals[/{id}/decide]` | `13` |
| **Admin Class Assignments** (`QE-103`) | 5 | `GET /admin/class-assignments`, `POST/DELETE /admin/class-assignments/{bcs\|advisor}[/{id}]` | `14` |
| **Admin Imports & Templates** (`QE-104`, `QE-62`) | 10 | `POST /admin/imports/{departments\|specializations\|intake-programs\|classes\|students}` + `GET .../template` | `14` |
| **Tổng cộng** | **55** | **55 / 55 endpoint REST đăng ký trong `QNU-Events-BE`** | **`01`–`14`** |

---

## 4. Lưu ý Bảo mật & Vận hành (`R7`, `TBD-SEC-03`)
- **Không commit bí mật (`R7`):** `jwtSecret` và `qrSigningSecret` khai báo trong `vars:secret`; `run-bruno.ps1` ẩn cả `Authorization` và `Cookie` khỏi báo cáo HTML/JUnit/JSON.
- **0 PII thật:** Mọi tệp trong `fixtures/` sử dụng 100% dữ liệu synthetic (`BRU901`, `9901`, `K49_9901_BRU`, `4999010001..0002`, `@example.test`).
- **Tương thích bộ Seed 3.000 SV (`QE-27`):** `prepare-bruno-data.sql` và `cleanup-bruno-data.sql` cô lập tuyệt đối theo tiền tố `[BRU-*]` / `bruno_*` / `499901%` và không bao giờ `UPDATE`/`DELETE` bảng `audit_logs` hay chạm bản ghi `qa_*` / `DemoDataSeeder`.
