# Báo cáo Kiểm thử Phủ định Phân quyền & Phạm vi Dữ liệu 5 Vai trò — QNU-Events (`QE-51` / Subsumed `QE-50`)

> **Dự án:** QNU-Events (Hệ thống Quản lý và Điểm danh Sự kiện Trường Đại học Quy Nhơn)  
> **User Story / Task:** `QE-51` (`[NFR-QUAL-009]` Kiểm thử tích hợp End-to-End & Phủ định phân quyền 5 vai trò toàn hệ thống, *In Progress*) — Task **`[QA-RBAC/Subsumed QE-50]`** (*Kiểm thử phủ định phân quyền & phạm vi dữ liệu cho cả 5 vai trò*)  
> **Owner QA:** Đội ngũ QA / A2 (`@YangKlee`)  
> **Ngày thực thi (`UTC+7`):** `20/12/2026` (`17:10 – 18:02 +07:00`)  
> **Nhánh & Commit SHA xác minh:**
> - **Backend (`QNU-Events-BE`):** nhánh `test/QE-51-e2e-integration-and-rbac-negative` (base `ac7f97bfc107a7ccc55acb5619eef8256f3d43dc`; **`0` thay đổi mã nguồn sản xuất `src/main/**`**)
> - **Frontend (`QNU-Events-FE` — strictly READ-ONLY):** nhánh `develop` @ `8a07a8551da2442fb963fece6cd8257dd487c67e` (`git status --short` bất biến trước & sau: chỉ còn tệp `?? PR_DESCRIPTION.md` có sẵn)
> **Thư mục bằng chứng (Test Evidence):** [`docs/Test_Evidence/RBAC_QE50/`](../Test_Evidence/RBAC_QE50/README.md)

---

## Hồ sơ Môi trường Thực thi (`R1`)

| Hạng mục | Giá trị thực tế ghi nhận |
|---|---|
| **Hệ điều hành** | Microsoft Windows 11 Home Single Language (`10.0.26300`, Build `26300`) |
| **CPU & RAM** | 12th Gen Intel(R) Core(TM) `i5-12450H` (`8` nhân vật lý / `12` luồng) · `15,70 GB` RAM |
| **Java / Maven** | Java `25.0.4` LTS (target bytecode Java `21`) · Spring Boot `4.1.2` |
| **Docker & PostgreSQL** | Docker Engine `29.6.2` · **`PostgreSQL 17.11`** (`postgres:17-alpine`, `x86_64-pc-linux-musl`, `127.0.0.1:5432/qnu_events`) |
| **Trình duyệt & FE Runtime** | Google Chrome `159.0.8154.108` · Vite `8.3.6` (`http://localhost:5173`) |
| **Biến môi trường `verify -Pintegration`** | `DB_POOL_SIZE=12`, `SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE=1`, `SPRING_DATASOURCE_HIKARI_IDLE_TIMEOUT=10000` (trùng khớp `.github/workflows/ci.yml`, `QE-84`) |

> [!NOTE]
> **Ghi chú minh bạch `twg` Jira (`R10` / `R12`):** Tài khoản `twg` trong môi trường hiện tại không có quyền truy cập `QE-51` / `QE-50` (`Issue does not exist or you do not have permission to see it`), nên không thực hiện thao tác ghi lên Jira hay chỉnh sửa `docs/scrum/jira-change-log.md` (giữ nhất quán với báo cáo `QE-46`).

---

## 1. Tổng quan Kết quả Thực thi Đa tầng (`R1` / `R2`)

| # | Tầng kiểm thử | Phạm vi | Tổng | Đạt | Lỗi | Bỏ qua | Thời lượng | Bằng chứng |
|---:|---|---|---:|---:|---:|---:|---:|---|
| 1 | **Security & RoleMatrix Unit Tests** | `SessionJwtValidatorTest` (`4`), `SecurityConfigurationTest` (`110`), `RoleMatrixTest` (`476` = `79 × 6 + 2`), `SensitiveDataExposureTest` (`4`) | **594** | **594** | 0 | 0 | `17.877 s` | [`01_role_matrix_unit_test.txt`](../Test_Evidence/RBAC_QE50/01_role_matrix_unit_test.txt) |
| 2 | **Targeted RBAC / Data-Scope IT (20 lớp)** | Lần 1: `RbacFiveRoleNegativeIT` + 19 lớp IT bảo mật/phạm vi trên PG `17.11` *(1 lỗi fixture tại `rbacNeg03:583`)* | 233 | 232 | 1 *(fixture)* | 0 | `04:02 min` | [`02_rbac_data_scope_negative_it.txt`](../Test_Evidence/RBAC_QE50/02_rbac_data_scope_negative_it.txt) |
| 2b | **`RbacFiveRoleNegativeIT` (rerun sau sửa fixture)** | Bổ sung 2 nhánh: chưa đăng ký → `403 NOT_REGISTERED` & đã đăng ký sai `attendanceId` → `404 NOT_FOUND` | **10** | **10** | 0 | 0 | `54.812 s` | [`02b_rbac_five_role_negative_it_rerun.txt`](../Test_Evidence/RBAC_QE50/02b_rbac_five_role_negative_it_rerun.txt) |
| 3 | **Full Backend `verify -Pintegration` (`R5`)** | `66` lớp Unit (`1.201`) + `68` lớp IT (`609`) trên PG `17.11` sạch (`0` Selenium chạy nhầm) | **1.810** | **1.810** | 0 | 0 | `11:49 min` | [`03_full_backend_verify_integration.txt`](../Test_Evidence/RBAC_QE50/03_full_backend_verify_integration.txt) |
| 4 | **Selenium Full-Stack 5-Role RBAC UI** | `AuthHardeningAndRbacSeleniumTest` (`3`) + `RbacFiveRoleNegativeSeleniumTest` (`4`) trên live BE `:8080` + FE read-only `:5173` + PG `17.11` | **7** | **7** | 0 | 0 | `01:47 min` | [`04_selenium_5role_rbac_negative.txt`](../Test_Evidence/RBAC_QE50/04_selenium_5role_rbac_negative.txt) + `14` PNG |
| 5 | **Live HTTP API Negative Probes** | Ẩn danh, thu hồi phiên, 5 vai trò trên API Sprint 3, xác thực thực nghiệm `OBS-RBAC-01` & `OBS-RBAC-02`, kiểm tra `curl.exe` raw JSON `401`/`403` | **35** probes + `2` `curl` | **Đạt kỳ vọng** *(ghi nhận `OBS-RBAC-01/02`)* | 0 lỗi vượt rào | 0 | `~10 s` | [`05_live_api_negative_probe_log.txt`](../Test_Evidence/RBAC_QE50/05_live_api_negative_probe_log.txt) |

**Ghi chú minh bạch các lần chạy trung gian (`R1`):**
- Ở bước `2` (`02_rbac_data_scope_negative_it.txt`), `RbacFiveRoleNegativeIT.rbacNeg03:583` fail `expected:<404> but was:<403>` do tài khoản `sv002` chưa được đăng ký vào `pastEvent`, khiến `AppealService` từ chối sớm bằng `403 NOT_REGISTERED` trước bước kiểm `attendanceBelongsTo` (`404 NOT_FOUND`). Đã giữ cả log lần 1 và bổ sung assertion cho cả 2 nhánh ở lần chạy lại (`02b`: `10/10 PASS`).
- Lần chạy đầu của toàn bộ `verify -Pintegration` không đặt biến môi trường Hikari đã chạm giới hạn `max_connections=100` mặc định của PostgreSQL (`FATAL: sorry, too many clients already`); khi chạy lại với đúng cấu hình CI từ `.github/workflows/ci.yml` (`QE-84`), toàn bộ `1.810/1.810` test đạt **`BUILD SUCCESS`** (`0` lỗi kết nối, `0` lỗi nghiệp vụ).

---

## 2. Độ phủ Ma trận Vai trò Tầng Bảo mật (`79 / 79` Endpoint × `6` Trạng thái)

Kết quả trực tiếp từ `RoleMatrixTest` (`476/476 PASS`, xác nhận `matrixCoversEveryRegisteredEndpoint` khớp tuyệt đối toàn bộ `@RestController` hiện đăng ký):
- **Tổng số endpoint REST:** **`79`** = **`55`** (Sprint 1–2) + **`24`** (Sprint 3).
- **Tổng số ca kiểm thử `RoleMatrixTest`:** `79` (ẩn danh) + `79 × 5 = 395` (5 vai trò: `STUDENT`, `CLASS_REPRESENTATIVE`, `EVENT_OWNER`, `CVHT`, `SYSTEM_ADMIN`) + `1` (`undeclaredRoutesAreDenied` — `denyAll`) + `1` (`matrixCoversEveryRegisteredEndpoint`) = **`476` ca**.

| Nhóm endpoint Sprint 3 (`24` endpoints mới) | Số lượng | Cho phép vai trò | Chặn `403` / `401` | Kiểm chứng JWT thật bổ sung |
|---|---:|---|---|---|
| **Auth / Credentials (`QE-73`, `QE-74`)** | 5 | `POST /auth/google`, `/forgot-password`, `/reset-password`, `/activate` (`PUBLIC`); `POST /auth/change-password` (`AUTH`) | Các route bảo vệ trả `401` khi không token | `GoogleAuthIT` (`6/6`), `PasswordCredentialIT` (`27/27`), `RBAC-NEG-02` |
| **Event Calendar & Participants (`QE-105`, `QE-75`)** | 2 | `GET /events/calendar` (`STUDENT`, `CVHT`, `EVENT_OWNER`); `GET /events/{id}/participants` (`EVENT_OWNER`) | Pure `BCS`/`ADMIN` → `403` (calendar); non-Owner → `403` (participants) | `RBAC-NEG-01`, `05`, `06`, `08`, `EventCalendarIT` (`19`), `EventParticipantsIT` (`18`) |
| **Attendance Export (`QE-63`)** | 3 | `GET /events/{id}/export`, `/exports/departments` (`EVENT_OWNER`, `SYSTEM_ADMIN`); `GET /admin/exports/events` (`SYSTEM_ADMIN`) | `STUDENT`/`BCS`/`CVHT` → `403`; `OWNER` → `403` trên `/admin/exports/events` | `RBAC-NEG-01`, `06`, `07`, `EventAttendanceExportIT` (`6`), `...QaSecurityAndDataIT` (`5`) |
| **Admin Account & Credential Links (`QE-35`, `QE-73`)** | 9 | `GET/POST /admin/users/**`, `POST .../activation-link`, `POST .../reset-link`, `GET /admin/departments` (`SYSTEM_ADMIN`) | 4 vai trò còn lại → `403`; `PATCH` → `403 denyAll` | `RBAC-NEG-01`, `02`, `07`, `AdminUserIT` (`28`), `AdminUserConcurrentRevocationIT` (`1`) |
| **Audit Log Search (`QE-23`, `QE-207`)** | 2 | `GET /admin/audit-logs`, `GET /admin/audit-logs/actions` (`SYSTEM_ADMIN`, chỉ đọc) | 4 vai trò còn lại → `403`; `POST`/`DELETE` → `403 denyAll` | `RBAC-NEG-01`, `AuditLogSearchIT` (`7`), Live probe `ADMIN_DENY_METHOD` |
| **Offline Sync (`QE-33`, `QE-76..78`)** | 1 | `POST /events/{id}/attendance/offline-sync` (`STUDENT`) | Pure `BCS`/`CVHT`/`OWNER`/`ADMIN` → `403` | `RBAC-NEG-01`, `09`, `OfflineSyncIT` (`11`) |
| **No-show Restrictions (`QE-14`)** | 2 | `GET /me/restrictions` (`STUDENT`); `POST /restrictions/{id}/lift` (`EVENT_OWNER`) | Vai trò sai → `403` | `RBAC-NEG-01`, `03`, `06`, `07`, `StudentMyRestrictionsIT` (`2`), `NoShowRestrictionIT` (`7`) |
| **Tổng cộng Sprint 3** | **24** | — | — | **`19/19` endpoint bảo vệ Sprint 3 quét JWT thật trong `RBAC-NEG-01`** (+ `5` endpoint Auth trong `RoleMatrixTest`/IT riêng) |

---

## 3. Ma trận Kiểm thử Phủ định Phạm vi Dữ liệu 5 Vai trò (`RbacFiveRoleNegativeIT` — `10/10 PASS`)

Toàn bộ `10` ca trong [`src/test/java/vn/edu/qnu/events/e2e/RbacFiveRoleNegativeIT.java`](../../src/test/java/vn/edu/qnu/events/e2e/RbacFiveRoleNegativeIT.java) chạy với **JWT thật** từ `AuthService.login(...)` và kèm đối chứng dương (positive control) trên PostgreSQL `17.11`:

| Mã ca | Mô tả phủ định & đối chứng dương | Tham chiếu checklist | Kết quả |
|---|---|---|---|
| **`RBAC-NEG-01`** | Quét `33` endpoint (`19` Sprint 3 bảo vệ + `14` cốt lõi Sprint 1–2) × `6` trạng thái (ẩn danh + 5 vai trò) + `4` method không khai báo × `5` vai trò (`218` lượt khẳng định JWT thật) | §2, `S-24..S-27` | **PASS** |
| **`RBAC-NEG-02`** | Thiếu header / `Basic` / JWT sai định dạng / giả mạo claim `"SYSTEM_ADMIN"` → `401 UNAUTHENTICATED`; `logout`, `logout-all`, admin `lock`, `revoke-role`, `change-password` → JWT cũ lập tức `401 SESSION_REVOKED` | `QE-30`, `S-21`, `S-23` | **PASS** |
| **`RBAC-NEG-03`** | `STUDENT`: `sv003` (`K49CNTT2`) không thấy `DRAFT`/`CANCELLED`/`K49CNTT1` (`404` / `403 NOT_IN_AUDIENCE`), `sv001` không thấy `gpsLat`/`gpsLng` (`null`), Anti-IDOR `?studentId=`/`X-Student-Id` bị bỏ qua trên `/me/history`, `/me/restrictions`, `/me/appeals`, chưa đăng ký gửi `appeals` (`403 NOT_REGISTERED`) vs đã đăng ký dùng `attendanceId` SV khác (`404`), escalate đơn SV khác (`404`), đọc thông báo SV khác (`404`), người nộp hộ xem ảnh minh chứng (`404` vs chính chủ `200` + `no-store`) | `S-01`, `S-05`, `S-06b`, `S-08`, `S-11..S-14`, `S-16`, `S-20` | **PASS** |
| **`RBAC-NEG-04`** | Pure `CLASS_REPRESENTATIVE`: `/events` rỗng `0`, `/events/{id}` `404`; khác lớp `approve`/`reject` → `403` (DB giữ `PENDING`), `/file` → `404`; thu hồi `bcs_class_assignment` → cùng JWT mất quyền tức thì (`A-QE103-02`); gán lớp nhưng không có vai trò `BCS` → vẫn `403` (`A-QE103-01`) | `S-10`, `S-11`, `S-17` | **PASS** |
| **`RBAC-NEG-05`** | `CVHT`: ẩn đơn khác lớp & đơn `assigned_role='EVENT_OWNER'` (`404`); xem `/file` khi chưa có đơn `CVHT` (`404`) hoặc khác lớp (`404`) vs đúng lớp có đơn (`200`); `/calendar` ẩn `DRAFT`/khác lớp, `?as=OWNER\|STUDENT` → `403`; thu hồi `advisor_class_assignment` mất quyền tức thì; gán lớp thiếu role `CVHT` → `403` | `S-11`, `S-15`, `S-18` | **PASS** |
| **`RBAC-NEG-06`** | `EVENT_OWNER` chéo (`owner02` vs `owner01`): ẩn trên `/events`, `/calendar`, `/owner/appeals`; `GET /events/{id}`/`/participants`/`/export` (kể cả filter sai, ghi audit `EVENT_EXPORT_DENIED`)/`/file`/`/owner/appeals/{id}/decide` → `404`; `PUT`/`preview`/`publish`/`PATCH state`/`cancel` (body rỗng)/`DELETE draft`/`/qr`/`restrictions/{id}/lift` (body rỗng, ghi audit `RESTRICTION_LIFT DENIED`) → `403`; `owner01` không quyết định đơn vòng 1 gán `CVHT` (`404`) | `S-02..S-04`, `S-11`, `S-15`, `S-19`, `S-22`, **`S-24` (mới)** | **PASS** |
| **`RBAC-NEG-07`** | `SYSTEM_ADMIN`: đối chứng dương export `QE-63` (`200`); bị chặn gỡ chế tài (`403`); tự khóa (`403 SELF_LOCK`), tự gỡ `SYSTEM_ADMIN` (`403 SELF_ADMIN_REVOKE`), gỡ role cuối (`400`), cấp `EVENT_OWNER` thiếu/sai `unitId` (`400`), thu hồi BCS sai đường dẫn (`404`), phát activation-link khi đã có MK (`400 PASSWORD_ALREADY_SET`), phát reset-link tài khoản `LOCKED` (`400 USER_LOCKED`) | `S-17`, `S-21`, `S-23` | **PASS** |
| **`RBAC-NEG-08`** | Đa vai trò (`EVENT_OWNER + STUDENT`, `CVHT + EVENT_OWNER`): `?as=STUDENT` ẩn GPS & ẩn `DRAFT` của chính mình (`404`), `?as=OWNER` trên sự kiện người khác (`404`), `?as=` thiếu role (`403`), không thể quyết định chéo `assigned_role` giữa `/advisor/appeals` và `/owner/appeals` (`404`) | `S-18`, **`S-25` (mới)** | **PASS** |
| **`RBAC-NEG-09`** | `POST /events/{id}/attendance/offline-sync`: ẩn danh `401`, pure `BCS`/`CVHT`/`OWNER`/`ADMIN` `403`, sự kiện lạ `404`, SV ngoài lớp/chưa đăng ký `REJECTED 403 NOT_REGISTERED`, `allow_offline_sync=false` `REJECTED 403 FORBIDDEN (OFFLINE_SYNC_DISABLED)`, `DRAFT`/`CANCELLED` `REJECTED 409 EVENT_NOT_PUBLISHED`, `0` dòng `attendances` rác | **`S-26` (mới)** | **PASS** |
| **`RBAC-NEG-10`** | Đủ `5` header bảo mật (`X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Cache-Control: no-store`, `Referrer-Policy: no-referrer`, `CSP: default-src 'none'; frame-ancestors 'none'`) & `0` rò rỉ stacktrace/tên lớp/SQL/`storageKey`/`passwordHash`/`googleSub`/`gpsLat`/`gpsLng` trên các phản hồi `401`/`403`/`404` đại diện 5 vai trò | `QE-164`, **`S-27` (mới)** | **PASS** |

*Ghi chú đối chiếu:* Bộ IT gốc `DataScopeNegativeIT` (`3/3`), `SecurityHeadersIT` (`6/6`), `EvidenceFileIT` (`14/14`), `EvidenceReviewIT` (`6/6`), `AppealReviewIT` (`21/21`), `EventAttendanceExportIT` (`6/6`), `EventAttendanceExportQaSecurityAndDataIT` (`5/5`), `AdminUserIT` (`28/28`), `AdminUserConcurrentRevocationIT` (`1/1`), `AuditLogSearchIT` (`7/7`), `ClassAssignmentIT` (`28/28`), `EventCalendarIT` (`19/19`), `EventParticipantsIT` (`18/18`), `StudentMyRestrictionsIT` (`2/2`), `NoShowRestrictionIT` (`7/7`), `OfflineSyncIT` (`11/11`), `PasswordCredentialIT` (`27/27`), `GoogleAuthIT` (`6/6`), `SharedKernelSecurityIT` (`8/8`) đều đạt **`100% PASS`** trong `verify -Pintegration` (`03_full_backend_verify_integration.txt`).

---

## 4. Kiểm thử Phủ định Giao diện & Route Guard 5 Vai trò (Selenium Full-Stack `7/7 PASS`)

Mới bổ sung [`src/test/AutomationTest/SeleniumTest/RbacFiveRoleNegativeSeleniumTest.java`](../../src/test/AutomationTest/SeleniumTest/RbacFiveRoleNegativeSeleniumTest.java) chạy kết hợp cùng `AuthHardeningAndRbacSeleniumTest` trên live BE `:8080` + Read-Only FE `:5173` (`Chrome 159.0.8154.108`):

| Mã ca | Kết quả | Thời lượng | Nội dung kiểm chứng | Ảnh bằng chứng |
|---|---|---:|---|---|
| **`S2-AUTH-01..03`** (`AuthHardeningAndRbacSeleniumTest`) | **3/3 PASS** | `38.12 s` | Sidebar/header 5 vai trò, route guard Sprint 2, `rememberMe` silent refresh (không lưu JWT trong `localStorage`), `logout-all` | [`04_selenium_5role_rbac_negative.txt`](../Test_Evidence/RBAC_QE50/04_selenium_5role_rbac_negative.txt) |
| **`RBAC-UI-01`** | **PASS** | *(gộp trong `63.95 s`)* | Khách ẩn danh truy cập `14` route bảo vệ Sprint 3 (`/events`, `/events/new`, `/calendar`, `/history`, `/review`, `/advisor/appeals`, `/owner/appeals`, `/owner/restrictions`, `/admin/users`, `/admin/assignments`, `/admin/imports`, `/admin/audit-logs`, `/admin/exports`, `/change-password`) → đều về `/login` | [`RBAC-UI-01_Anonymous_RedirectLogin.png`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-01_Anonymous_RedirectLogin.png) |
| **`RBAC-UI-02`** | **PASS** | *(gộp)* | Ma trận chặn trái vai trò (`/unauthorized`) cho cả `5` vai trò (`STUDENT`, pure `CLASS_REPRESENTATIVE`, `CVHT`, `EVENT_OWNER`, `SYSTEM_ADMIN`) trên `15` route Sprint 3 (gồm cả `/events/{id}/edit`, `/events/{id}/qr`) | [`STUDENT`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-02_STUDENT_Unauthorized.png) · [`BCS`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-02_BCS_Unauthorized.png) · [`CVHT`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-02_CVHT_Unauthorized.png) · [`EVENT_OWNER`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-02_EVENT_OWNER_Unauthorized.png) · [`SYSTEM_ADMIN`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-02_SYSTEM_ADMIN_Unauthorized.png) |
| **`RBAC-UI-03`** | **PASS** | *(gộp)* | Sidebar cô lập đủ `5` vai trò — không hiển thị link trái vai trò nào trong DOM (đã gồm `/calendar`, `/owner/restrictions`, `/admin/users`, `/admin/audit-logs`, `/admin/exports`) | [`STUDENT`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-03_Sidebar_STUDENT.png) · [`BCS`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-03_Sidebar_BCS.png) · [`CVHT`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-03_Sidebar_CVHT.png) · [`EVENT_OWNER`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-03_Sidebar_EVENT_OWNER.png) · [`SYSTEM_ADMIN`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-03_Sidebar_SYSTEM_ADMIN.png) |
| **`RBAC-UI-04`** | **PASS** | *(gộp)* | URL trực tiếp sai phạm vi: `sv003` mở sự kiện `K49CNTT1` (ẩn nút đăng ký & tiêu đề), `sv001` mở `DRAFT`, `owner02` mở sự kiện `owner01` (ẩn nút `Chỉnh sửa`/`QR`); tài khoản `must_change_password = true` bị giữ tại `/change-password` | [`CrossClass_404`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-04_CrossClassStudent_404.png) · [`CrossOwner_404`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-04_CrossOwner_404.png) · [`MustChangePassword`](../Test_Evidence/RBAC_QE50/screenshots/RBAC-UI-04_MustChangePassword_Guard.png) |

---

## 5. Nhật ký Phát hiện & Quan sát QA (`R1` / `R8` — **`0` thay đổi `src/main/**`**)

- **Lỗi vượt rào RBAC giữa 5 vai trò mức `Blocker` / `Critical`:** **`0` lỗi**. Mọi endpoint đều chặn đúng theo `RoleMatrixTest` (`79/79`), `RbacFiveRoleNegativeIT` (`10/10`), `verify -Pintegration` (`1.810/1.810`), Selenium (`7/7`) và probe HTTP sống.
- **Các quan sát QA cần PO/Owner xem xét xử lý ở ticket riêng (tuân thủ nghiêm `R8` — không âm thầm sửa ngoài phạm vi QA):**

| Mã | Mức đề xuất | Phát hiện thực nghiệm (`05_live_api_negative_probe_log.txt`) | Rủi ro & Khuyến nghị | Chủ sở hữu |
|---|---|---|---|---|
| **`OBS-RBAC-01`** | **Medium** *(Logic / SoD)* | Tài khoản dual-role `STUDENT + CLASS_REPRESENTATIVE` được gán lớp `K49CNTT1` nộp minh chứng cho chính mình rồi gọi `POST /api/v1/review/evidences/{selfEvId}/approve` → **`HTTP 200`**, `attendances.status` chuyển thành **`ACCEPTED`**. *(Nguyên nhân: `EvidenceReviewService.decide` chỉ kiểm tra `hasActiveBcsAssignment(bcs.userId(), initial.classId())`, chưa kiểm tra `bcs.userId().equals(initial.studentId())`.)* | Vi phạm nguyên tắc tách biệt nhiệm vụ (Separation of Duties): BCS kiêm SV có thể tự duyệt minh chứng cho chính mình. Đề xuất chặn `403 FORBIDDEN` khi `reviewerId == studentId` (và cân nhắc chặn cả khi `reviewerId == submittedBy` với nộp hộ). | **A3** (`evidence/`) |
| **`OBS-RBAC-02`** | **Medium** *(Auth Hardening)* | Tài khoản có `must_change_password = true` đăng nhập lấy JWT rồi gọi trực tiếp `GET /api/v1/auth/me` → **`HTTP 200`** và `GET /api/v1/events` → **`HTTP 200`**. *(FE `RequireRole` có chặn và chuyển hướng `/change-password`, nhưng Backend chưa chặn gọi API nghiệp vụ khi cờ `must_change_password = true`.)* | Người dùng mới import/chưa đổi mật khẩu có thể gọi thẳng API bằng token để bỏ qua bước đổi mật khẩu ở UI. Đề xuất thêm filter hoặc kiểm tra tập trung chỉ cho phép `/auth/me`, `/auth/change-password`, `/auth/logout*` khi `must_change_password = true`. | **A0 / A1** (`auth/`, `config/`) |
| **`OBS-RBAC-03`** | **Low** *(Consistency)* | Không đồng nhất giữa `403` và `404` đối với dữ liệu ngoài phạm vi giữa các module: `events` write/QR/cancel/delete, `review/evidences` approve/reject, `restrictions/lift` trả **`403`**; còn `events/{id}` GET, `participants`, `export`, `review/evidences/{id}/file`, `appeals`, `notifications` trả **`404`**. | Đã ghi nhận trước đó tại `sprint2-role-negative-checklist.md` §4; ID là UUID ngẫu nhiên nên rủi ro dò ID thấp. Đề xuất PO/Tech Lead chốt một chính sách thống nhất. | **A1 / A3 / A4** |
| **`OBS-RBAC-04`** | **Low** *(Docs Sync)* | `docs/security/sprint2-role-negative-checklist.md` §3 hiện liệt kê đến `S-23`; chưa bổ sung 4 nhóm kiểm tra mới của Sprint 3 (`S-24`: `restrictions/{id}/lift` chéo Owner; `S-25`: multi-role `?as=` & cross-round appeal; `S-26`: `offline-sync` scope/flag; `S-27`: security headers trên `401`/`403`/`404` của cả 5 vai trò). | Đã kiểm chứng tự động đầy đủ trong `RbacFiveRoleNegativeIT`; đề nghị A4 đồng bộ vào checklist bảo mật (tránh chạm tệp A4 theo `R8`). | **A4** (`docs/security/`) |

*Lưu ý bổ sung về bằng chứng HTTP sống:* Trong `05_live_api_negative_probe_log.txt`, PowerShell 5.1 `Invoke-WebRequest` trả luồng rỗng khi đọc body của `401`/`403` do Spring Security filter ghi thẳng `response.getOutputStream()`; mục §5 của log đã bổ sung kết quả **`curl.exe -sS -i`** trực tiếp xác nhận cả `401` (`UNAUTHENTICATED`) lẫn `403` (`FORBIDDEN`) đều trả đúng envelope `ApiError` JSON kèm `traceId` và đủ bộ header bảo mật (`nosniff`, `DENY`, `no-store`, `no-referrer`, `CSP: default-src 'none'; frame-ancestors 'none'`).

---

## 6. Kiểm toán Tuân thủ Quy tắc (`AGENTS.md` R1–R8)

| Quy tắc | Kết quả xác minh |
|---|---|
| **`R1` — Không bịa số liệu** | `100%` số liệu lấy từ log thật trong `docs/Test_Evidence/RBAC_QE50/` (ghi nhận trung thực cả lần chạy lỗi fixture `02` và phát hiện `OBS-RBAC-01/02`). |
| **`R2` — Không làm yếu test** | `0` `@Disabled` trong toàn bộ `src/test/**`; `0` `-DskipTests`; `0` xóa assertion. |
| **`R3` / `R4` — Branch & Commit** | Commit nguyên tử trên `test/QE-51-e2e-integration-and-rbac-negative` theo Conventional Commits có `[QE-51]`. |
| **`R5` — Kiểm chứng trước commit** | Full `verify -Pintegration` đạt **`1.810/1.810 PASS`**; mặc định `.\mvnw.cmd -B -ntp test` và `verify` xanh trước khi commit. |
| **`R7` — Không lộ secret / PII** | `0` JWT thô (`eyJhbGci`), `0` secret thật, `0` QR token/cookie/bcrypt hash, `0` PII thật trong toàn bộ test và tệp bằng chứng (`17` chuỗi Bearer JWT từ dump lỗi MockMvc trong `02_rbac_data_scope_negative_it.txt` đã che thành `<REDACTED_JWT>`); `data/` không được stage vào git. |
| **`R8` — Tôn trọng phạm vi** | **`0`** thay đổi trong `src/main/**`, `src/test/java/vn/edu/qnu/events/security/**`, `docs/security/**` và **`QNU-Events-FE`** (`git status --short` bất biến: `?? PR_DESCRIPTION.md`). |

---

## 7. Truy vết Commit trên `QNU-Events-BE` (`test/QE-51-e2e-integration-and-rbac-negative`)

| # | Commit message | Phạm vi tệp |
|---:|---|---|
| 1 | `test(e2e): add 5-role RBAC and data-scope negative integration suite (QE-50) [QE-51]` | `src/test/java/vn/edu/qnu/events/e2e/RbacFiveRoleNegativeIT.java` |
| 2 | `test(e2e): add Sprint 3 5-role RBAC negative Selenium UI suite (QE-50) [QE-51]` | `src/test/AutomationTest/SeleniumTest/config/SeleniumDbHelper.java`, `src/test/AutomationTest/SeleniumTest/RbacFiveRoleNegativeSeleniumTest.java` |
| 3 | `docs(test): add QE-50 5-role RBAC negative test evidence and report [QE-51]` | `docs/Test_Evidence/RBAC_QE50/**`, `docs/test/sprint3-rbac-negative-test-report.md` |

### Kết luận `[QA-RBAC/Subsumed QE-50]` (`QE-51`)

- **Phân quyền 5 vai trò (RBAC `79/79` endpoint, cô lập phạm vi dữ liệu `S-01..S-27`, Route Guard `15` route FE & live HTTP):** **✅ PASS (`0` lỗi vượt rào Blocker/Critical)**.
- **Khuyến nghị theo dõi trước phát hành cuối (`QE-10`):** Xếp ticket xử lý **`OBS-RBAC-01`** (chặn BCS tự duyệt minh chứng của chính mình — A3) và **`OBS-RBAC-02`** (chặn API nghiệp vụ ở BE khi `must_change_password = true` — A0/A1).
