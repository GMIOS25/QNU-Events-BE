# Chính sách Phân quyền RBAC 5 Vai trò & Kiểm soát Truy cập Dữ liệu (`QE-110` / `QE-228`)

> **Nguồn sự thật kỹ thuật:** Tài liệu này được đối chiếu trực tiếp với [`SecurityConfiguration.java`](../../src/main/java/vn/edu/qnu/events/config/SecurityConfiguration.java), [`RoleMatrixTest.java`](../../src/test/java/vn/edu/qnu/events/security/RoleMatrixTest.java) (`81` endpoint REST × `6` trạng thái = `486` ca + `2` guard cấu trúc = **`488` test**), [`CurrentUser.java`](../../src/main/java/vn/edu/qnu/events/common/CurrentUser.java), [`V2__sprint2_core_extensions.sql`](../../src/main/resources/db/migration/V2__sprint2_core_extensions.sql) (`ck_user_role_valid`), [`docs/decisions.md`](../decisions.md) (`A-06`, `ARCH-A04`, `A-REV-01`, `A-REV-02`, `A-QE55-02`) và [`docs/security/sprint2-role-negative-checklist.md`](../security/sprint2-role-negative-checklist.md).  
> **Cập nhật gần nhất:** `01/01/2027` (Sprint 4 — đồng bộ sau `QE-226`, `c60d7e3`).

---

## 1. Danh mục 5 Vai trò Hệ thống (`user_role`)

| Vai trò (`role`) | Đối tượng | Thẩm quyền & Phạm vi dữ liệu thực tế (Server-enforced `R9`) | Tài khoản seed demo (`DemoDataSeeder`, profile `dev`/`demo`) |
|---|---|---|---|
| `STUDENT` | Sinh viên | Chỉ dữ liệu cá nhân (`userId`, `classId`): xem sự kiện công bố đúng lớp (`GET /events`, `GET /events/calendar`, `GET /events/{id}`), đăng ký/hủy giữ suất, điểm danh QR/GPS/Evidence/Proxy/Offline Sync, xem lịch sử tham gia, nộp & phúc khảo khiếu nại cá nhân, xem chế tài cá nhân, xem tệp minh chứng của chính mình. | `sv001`, `sv002` (`K49CNTT1`), `sv003` (`K49CNTT2`) |
| `CLASS_REPRESENTATIVE` | Ban cán sự lớp (BCS) | Duyệt/từ chối minh chứng **Vòng 1** trong phạm vi các lớp được phân công qua bảng `bcs_class_assignment` (`GET /review/evidences`, `GET /review/evidences/events`, `POST /review/evidences/{id}/approve\|reject`, `GET /review/evidences/{id}/file`). **Lưu ý multi-role:** Role `CLASS_REPRESENTATIVE` đứng độc lập **không** tự cấp quyền `STUDENT` (nhận `403` trên `/events`, `/registrations`, `/attendance`); tài khoản BCS kiêm sinh viên sẽ có đồng thời cả 2 role `[STUDENT, CLASS_REPRESENTATIVE]`. | *(Cấp qua Admin / `bcs_class_assignment` hoặc `load-qa-dataset.ps1`)* |
| `CVHT` | Cố vấn học tập | Phạm vi các lớp được phân công qua bảng `advisor_class_assignment`: xem lịch sự kiện lớp phụ trách qua `GET /api/v1/events/calendar`, xử lý **Khiếu nại Vòng 1** (`GET /advisor/appeals`, `POST /advisor/appeals/{id}/decide`) cho đơn chứng minh có tham gia, và xem tệp minh chứng gắn với đơn thuộc lớp phụ trách (`GET /review/evidences/{id}/file`). **Không** xử lý phúc khảo Vòng 2, **không** duyệt minh chứng BCS, **không** có endpoint tổng hợp điểm rèn luyện (DRL) trong MVP, và nhận `403` trên `GET /events` / `GET /events/{id}`. | `cvht01` (`K49CNTT1`) |
| `EVENT_OWNER` | Chủ sự kiện / BTC | Chỉ sự kiện do mình sở hữu (`events.owner_id = currentUser.userId()`; gắn metadata đơn vị `app_user.unit_id`): toàn bộ vòng đời sự kiện (CRUD, preview, publish, đóng/mở trạng thái, hủy, xóa nháp, phát QR động, xem danh sách người tham gia kèm cờ cảnh báo GPS `suspiciousFlag` chỉ dành cho owner, xuất báo cáo CSV/XLSX), xử lý **Phúc khảo Vòng 2** & tuyến thẳng **`NO_SHOW_WAIVER`** (`GET/POST /owner/appeals*`), xem hàng chờ & gỡ chế tài No-show của sự kiện mình sở hữu (`GET /owner/restrictions`, `POST /restrictions/{id}/lift`), xem tệp minh chứng thuộc sự kiện mình sở hữu. | `owner01`, `owner02` |
| `SYSTEM_ADMIN` | Quản trị hệ thống | Quản trị tài khoản & vai trò (`/admin/users*`), cấp liên kết kích hoạt/đặt lại mật khẩu, quản trị phân công lớp BCS/CVHT (`/admin/class-assignments*`), import CSV/XLSX danh mục học thuật & sinh viên (`/admin/imports/*`), tra cứu danh mục lớp/khoa & xuất báo cáo điểm danh toàn hệ thống (`/classes`, `/admin/departments`, `/admin/exports/events`, `/exports/departments`, `/events/{id}/export`), tra cứu **Audit Log** chỉ-đọc (`/admin/audit-logs*`). **Không phải business operator/reviewer (`A-06`, `A-REV-01`):** bị từ chối **`403 Forbidden`** trên mọi API xem/tạo/sửa/công bố/hủy/xóa/QR/participants sự kiện, mọi API sinh viên, mọi API duyệt/xem tệp minh chứng (`/review/evidences*` kể cả `/file`), mọi API xử lý khiếu nại và gỡ chế tài. | `admin01` |

---

## 2. Tóm tắt Ma trận Kiểm soát Truy cập Theo Nhóm Chức năng

> **Quy ước:** `Allow` = tầng vai trò `SecurityConfiguration` cho qua (`200` trên mock controller); dịch vụ tiếp tục kiểm tra phạm vi dữ liệu (`owner_id`, `bcs_class_assignment`, `advisor_class_assignment`, `student_id`) và trả `403`/`404` nếu ngoài phạm vi (`DataScopeNegativeIT`). `Deny (403)` = chặn ngay tại `SecurityFilterChain`.

| Nhóm Tài nguyên / Hành động | `STUDENT` | `CLASS_REPRESENTATIVE` | `CVHT` | `EVENT_OWNER` | `SYSTEM_ADMIN` |
|---|---|---|---|---|---|
| Auth công khai (`login`, `google`, `refresh`, `forgot-password`, `reset-password`, `activate`) | Public | Public | Public | Public | Public |
| Phiên cá nhân, thông báo & danh mục (`logout`, `logout-all`, `me`, `change-password`, `/me/notifications*`, `/activity-categories`) | Own | Own | Own | Own | Own |
| Danh sách & chi tiết sự kiện (`GET /events`, `GET /events/{id}`) | Allow *(ẩn GPS tọa độ chính xác, ẩn nháp/hủy/ngoài lớp → `404`)* | **Deny (`403`)** | **Deny (`403`)** | Allow *(chỉ sự kiện sở hữu, hiện GPS)* | **Deny (`403`)** |
| Lịch sự kiện theo vai trò (`GET /events/calendar`) | Allow *(lớp mình)* | **Deny (`403`)** | Allow *(lớp được phân công)* | Allow *(sự kiện sở hữu)* | **Deny (`403`)** |
| CRUD / Preview / Publish / State / Cancel / Delete / QR / Participants (`EVENT_OWNER`) | **Deny (`403`)** | **Deny (`403`)** | **Deny (`403`)** | **Own events only** *(gồm GPS `suspiciousFlag`)* | **Deny (`403`)** |
| Xuất báo cáo điểm danh (`GET /events/{id}/export`, `GET /exports/departments`, `GET /classes`) | **Deny (`403`)** | **Deny (`403`)** | **Deny (`403`)** | Own events / lookup | **Allow** *(toàn hệ thống + `GET /admin/exports/events`)* |
| Đăng ký / Hủy giữ chỗ / Điểm danh (QR, GPS, Evidence, Proxy, Offline Sync) / Lịch sử / Chế tài cá nhân | **Allow (own)** | **Deny (`403`)** *(trừ khi kiêm `STUDENT`)* | **Deny (`403`)** | **Deny (`403`)** | **Deny (`403`)** |
| Duyệt minh chứng & dropdown sự kiện BCS (`GET /review/evidences`, `/events`, `approve`, `reject`) | **Deny (`403`)** | **Assigned classes only** | **Deny (`403`)** | **Deny (`403`)** | **Deny (`403`)** |
| Tải tệp minh chứng qua proxy (`GET /review/evidences/{id}/file`) | Own evidence | Assigned class | Assigned class *(có đơn khiếu nại)* | Own event | **Deny (`403`)** |
| Nộp / Phúc khảo / Xem khiếu nại cá nhân (`/events/{id}/appeals`, `/appeals/{id}/escalate`, `/me/appeals`) | **Allow (own)** | **Deny (`403`)** *(trừ khi kiêm `STUDENT`)* | **Deny (`403`)** | **Deny (`403`)** | **Deny (`403`)** |
| Xử lý Khiếu nại **Vòng 1** (`/advisor/appeals*`) | **Deny (`403`)** | **Deny (`403`)** | **Assigned classes (Round 1 only)** | **Deny (`403`)** | **Deny (`403`)** |
| Xử lý Khiếu nại **Vòng 2** & **`NO_SHOW_WAIVER`** (`/owner/appeals*`) | **Deny (`403`)** | **Deny (`403`)** | **Deny (`403`)** | **Own events (Round 2 & direct waiver)** | **Deny (`403`)** |
| Danh sách & Gỡ chế tài No-show (`/owner/restrictions`, `/restrictions/{id}/lift`) | **Deny (`403`)** | **Deny (`403`)** | **Deny (`403`)** | **Own events only** | **Deny (`403`)** |
| Quản trị User, Role, Credential Links, Phân công BCS/CVHT, Import CSV/XLSX, Audit Logs (`/admin/*`) | **Deny (`403`)** | **Deny (`403`)** | **Deny (`403`)** | **Deny (`403`)** | **Allow** |

---

## 3. Ma trận Đầy đủ 81 Endpoint REST × 5 Vai trò (`RoleMatrixTest` = `488` tests)

> Khớp **100% 1-đối-1** với `SecurityConfiguration.java` và `RoleMatrixTest.MATRIX` (`81` endpoint × `6` trạng thái [Khách + 5 vai trò] = `486` ca tham số hóa + `undeclaredRoutesAreDenied` + `matrixCoversEveryRegisteredEndpoint` = **`488` test**).  
> Ngoài 81 endpoint `/api/v1/**`, `GET /actuator/health` và `GET /actuator/health/**` mở `permitAll()` (với `show-details: never`), còn `/v3/api-docs/**` và `/swagger-ui/**` chỉ mở khi `springdoc.api-docs.enabled=true` (mặc định `false` ngoài `dev`). Mọi đường dẫn khác bị chặn bởi `anyRequest().denyAll()`.

| # | Method & Path (`/api/v1/...`) | Khách | `STUDENT` | `CLASS_REP` | `CVHT` | `EVENT_OWNER` | `SYSTEM_ADMIN` |
|---:|---|:---:|:---:|:---:|:---:|:---:|:---:|
| 1 | `POST /auth/login` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| 2 | `POST /auth/google` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| 3 | `POST /auth/refresh` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| 4 | `POST /auth/logout` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 5 | `POST /auth/logout-all` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 6 | `GET /auth/me` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 7 | `POST /auth/change-password` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 8 | `POST /auth/forgot-password` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| 9 | `POST /auth/reset-password` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| 10 | `POST /auth/activate` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| 11 | `GET /me/notifications` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 12 | `PATCH /me/notifications/{id}/read` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 13 | `PATCH /me/notifications/read-all` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 14 | `GET /activity-categories` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| 15 | `GET /events` | 401 | ✅ | 403 | 403 | ✅ | 403 |
| 16 | `GET /events/calendar` | 401 | ✅ | 403 | ✅ | ✅ | 403 |
| 17 | `GET /events/{id}` | 401 | ✅ | 403 | 403 | ✅ | 403 |
| 18 | `POST /events` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 19 | `PUT /events/{id}` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 20 | `GET /events/{id}/preview` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 21 | `POST /events/{id}/publish` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 22 | `PATCH /events/{id}/state` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 23 | `POST /events/{id}/cancel` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 24 | `DELETE /events/{id}` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 25 | `GET /events/{id}/qr` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 26 | `GET /events/{id}/participants` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 27 | `GET /events/{id}/export` | 401 | 403 | 403 | 403 | ✅ | ✅ |
| 28 | `GET /admin/exports/events` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 29 | `GET /exports/departments` | 401 | 403 | 403 | 403 | ✅ | ✅ |
| 30 | `GET /classes` | 401 | 403 | 403 | 403 | ✅ | ✅ |
| 31 | `GET /admin/class-assignments` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 32 | `POST /admin/class-assignments/bcs` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 33 | `POST /admin/class-assignments/advisor` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 34 | `DELETE /admin/class-assignments/bcs/{id}` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 35 | `DELETE /admin/class-assignments/advisor/{id}` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 36 | `GET /admin/users` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 37 | `GET /admin/users/{id}` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 38 | `POST /admin/users/{id}/grant-role` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 39 | `POST /admin/users/{id}/revoke-role` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 40 | `POST /admin/users/{id}/lock` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 41 | `POST /admin/users/{id}/unlock` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 42 | `POST /admin/users/{id}/activation-link` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 43 | `POST /admin/users/{id}/reset-link` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 44 | `GET /admin/departments` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 45 | `POST /admin/imports/students` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 46 | `GET /admin/imports/students/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 47 | `POST /admin/imports/departments` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 48 | `GET /admin/imports/departments/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 49 | `POST /admin/imports/specializations` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 50 | `GET /admin/imports/specializations/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 51 | `POST /admin/imports/intake-programs` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 52 | `GET /admin/imports/intake-programs/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 53 | `POST /admin/imports/classes` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 54 | `GET /admin/imports/classes/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 55 | `GET /admin/audit-logs` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 56 | `GET /admin/audit-logs/actions` | 401 | 403 | 403 | 403 | 403 | ✅ |
| 57 | `POST /events/{id}/registrations` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 58 | `GET /events/{id}/registrations/me` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 59 | `DELETE /events/{id}/registrations/me` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 60 | `POST /events/{id}/attendance/qr` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 61 | `POST /events/{id}/attendance/gps` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 62 | `POST /events/{id}/attendance/evidence` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 63 | `POST /events/{id}/attendance/proxy` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 64 | `POST /events/{id}/attendance/offline-sync` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 65 | `GET /events/{id}/attendance/me` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 66 | `GET /me/history` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 67 | `GET /review/evidences` | 401 | 403 | ✅ | 403 | 403 | 403 |
| 68 | `GET /review/evidences/events` | 401 | 403 | ✅ | 403 | 403 | 403 |
| 69 | `POST /review/evidences/{id}/approve` | 401 | 403 | ✅ | 403 | 403 | 403 |
| 70 | `POST /review/evidences/{id}/reject` | 401 | 403 | ✅ | 403 | 403 | 403 |
| 71 | `GET /review/evidences/{id}/file` | 401 | ✅ | ✅ | ✅ | ✅ | 403 |
| 72 | `POST /events/{id}/appeals` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 73 | `POST /appeals/{id}/escalate` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 74 | `GET /me/appeals` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 75 | `GET /advisor/appeals` | 401 | 403 | 403 | ✅ | 403 | 403 |
| 76 | `POST /advisor/appeals/{id}/decide` | 401 | 403 | 403 | ✅ | 403 | 403 |
| 77 | `GET /owner/appeals` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 78 | `POST /owner/appeals/{id}/decide` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 79 | `GET /me/restrictions` | 401 | ✅ | 403 | 403 | 403 | 403 |
| 80 | `GET /owner/restrictions` | 401 | 403 | 403 | 403 | ✅ | 403 |
| 81 | `POST /restrictions/{id}/lift` | 401 | 403 | 403 | 403 | ✅ | 403 |

---

## 4. Nguyên tắc Thực thi Kỹ thuật (Fail-Closed, Multi-Role & Data Scope)

1. **Fail-closed mặc định (`anyRequest().denyAll()`):** Mọi endpoint ngoài danh sách public bắt buộc có `Bearer` JWT hợp lệ được xác thực qua `SessionJwtValidator` (khớp bản ghi `auth_session` còn hiệu lực `revoked_at IS NULL AND expires_at > now`, tài khoản không bị khóa và `tokenVersion == app_user.auth_version`). Sau xác thực JWT, `MustChangePasswordFilter` chặn mọi API nghiệp vụ nếu `must_change_password = true` (chỉ mở các endpoint đổi mật khẩu / thông tin phiên / đăng xuất).
2. **Bảo vệ chống trôi cấu trúc (`RoleMatrixTest`):** `matrixCoversEveryRegisteredEndpoint()` quét toàn bộ `@RestController` thật trong `vn.edu.qnu.events` và yêu cầu tập endpoint khớp tuyệt đối với `MATRIX` (81 endpoint). Thêm hoặc sửa route mà không đồng bộ `SecurityConfiguration` + `RoleMatrixTest` sẽ làm fail build ngay lập tức.
3. **Helper chuẩn hóa role trong `CurrentUser` & Quy tắc hợp vai trò:**
   - Sử dụng `CurrentUser.hasRole(role)`, `isStudent()`, `isClassRepresentative()`, `isCvht()`, `isEventOwner()`, `isSystemAdmin()` — tự động chuẩn hóa tiền tố `ROLE_` và kiểm tra `roles != null`.
   - Khi một tài khoản có nhiều vai trò (ví dụ `[STUDENT, CLASS_REPRESENTATIVE]` hoặc `[CVHT, EVENT_OWNER]`), quyền tầng URL là **hợp (union)** của từng vai trò; các endpoint có góc nhìn đa vai trò (`GET /api/v1/events/calendar?as=...`) xác thực tham số `as` khớp đúng vai trò tài khoản đang sở hữu.
   - Tuyệt đối không dùng kiểm tra phủ định (`!isStudent()`) để cấp quyền nhạy cảm.
4. **Kiểm soát phạm vi dữ liệu & Quyền riêng tư ở tầng Service (`R9`):**
   - Mọi truy vấn theo lớp của `CLASS_REPRESENTATIVE` và `CVHT` đều đối chiếu trực tiếp bảng `bcs_class_assignment` / `advisor_class_assignment` (bản ghi chưa bị thu hồi) phía server — không bao giờ tin `classId` từ client.
   - Các trường cảnh báo gian lận GPS (`suspiciousFlag`, `suspiciousReason`, `checkinDistanceMeters`, `gpsAccuracyMeters`) chỉ được trả trên `GET /api/v1/events/{id}/participants` cho đúng `EVENT_OWNER` sở hữu sự kiện; mọi DTO phía `STUDENT` (`/attendance/me`, `/me/history`) tuyệt đối không chứa `suspiciousFlag` (`A-QE55-02`).
   - `GET /api/v1/review/evidences/{id}/file` kiểm tra phạm vi từng yêu cầu trong `EvidenceFileService` và trả `404` khi ngoài phạm vi (ẩn sự tồn tại tệp), đồng thời chặn cứng `SYSTEM_ADMIN` bằng `403` ngay ở tầng Security.
5. **Tách biệt ngữ cảnh FE (`401` vs `403`):**
   - `401 Unauthorized` (`UNAUTHENTICATED` / `SESSION_EXPIRED` / `SESSION_REVOKED`) → thử làm mới phiên bằng cookie `HttpOnly` refresh token; nếu thất bại thì điều hướng về `/login`.
   - `403 Forbidden` (`FORBIDDEN`) → điều hướng về trang `/unauthorized` (và riêng thao tác `POST /api/v1/events/{id}/publish` bị từ chối còn ghi nhận `EVENT_PUBLISH_DENIED` vào `audit_logs`).
