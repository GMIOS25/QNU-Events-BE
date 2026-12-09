# 01 · PRD — Product Requirements Document · QNU Events

> **Bộ tài liệu Vibe Coding (6/6):** **01 PRD** · [02 TRD](02-trd.md) · [03 App Flow](03-app-flow.md) · [04 UI/UX Brief](04-ui-ux-design-brief.md) · [05 Backend Schema](05-backend-schema.md) · [06 Implementation Plan](06-implementation-plan.md)
>
> **Nguồn sự thật (đã đối chiếu):** [`QNU_Event_SRS.docx`](../spec/QNU_Event_SRS.docx) (SRS v1.1, 28/11/2026), [Proposal v2](../spec/QNU_Event_Participation_Management_Project_Proposal_v2.docx), [`decisions.md`](../decisions.md), [`Design/quota-rules.md`](../Design/quota-rules.md), [`Design/v2-schema-blueprint.md`](../Design/v2-schema-blueprint.md), [`api/error-codes.md`](../api/error-codes.md), [`traceability-matrix.md`](../traceability-matrix.md).
>
> **Quy ước nhãn:** `✅ DONE (S1)` = đã có trên `main/develop` ở Sprint 1 · `🔲 TODO (S2)` / `🔲 TODO (S3)` = chưa xây, theo lịch Sprint 2 (23/11–06/12/2026) và Sprint 3 (07/12–20/12/2026) · `[Đề xuất]` = chỉ tiêu SRS gắn nhãn "chưa phê duyệt" · `[Assumption]` = giả định của tài liệu này, **chưa duyệt** (AGENTS.md `R11`).
>
> **Cách dùng cho AI coding agent:** Đọc theo thứ tự 01 → 06. PRD trả lời *"xây cái gì và vì sao"*. Mọi con số nghiệp vụ trong §7 là **hằng số bắt buộc**, không được tự đổi.

---

## 1. Tổng quan sản phẩm

| Mục | Nội dung |
|---|---|
| **Tên sản phẩm** | **QNU Events** — Hệ thống Quản lý Đăng ký và Xác thực Tham gia Hoạt động Sinh viên (QNU Event Participation Management System) |
| **Ý tưởng một dòng** | Ứng dụng web tập trung giúp Trường Đại học Quy Nhơn tổ chức sự kiện, giữ suất công bằng, xác thực sinh viên có mặt thật bằng QR động/GPS/ảnh minh chứng (kể cả khi mất mạng), tự áp chế tài no-show và xử lý khiếu nại minh bạch. |
| **Phạm vi triển khai** | MVP thí điểm tại **01 khoa, ~3.000 sinh viên**; nền dữ liệu nạp một chiều bằng CSV/Excel. |
| **Nền tảng** | Web responsive (ưu tiên trình duyệt di động cho sinh viên); Chrome/Edge/Firefox/Safari bản ổn định mới nhất. |
| **Vị thế** | Hệ thống **tiền đề** thu thập dữ liệu tham gia chuẩn hóa cho đánh giá rèn luyện về sau — **không** tự tính điểm rèn luyện tổng thể. |
| **Hiện trạng** | Sprint 1 hoàn tất lát cắt dọc (auth JWT, event draft→preview→publish, đăng ký giữ suất nguyên tử, QR động, lịch sử). Sprint 2–3 là phần còn lại của MVP (xem [06](06-implementation-plan.md)). |

### 1.1 Bối cảnh & vấn đề cần giải quyết

Hiện nhà trường quản lý đăng ký/điểm danh bằng Google Sheets, Google Forms, tài liệu chia sẻ và nhóm Zalo. Hậu quả:

| # | Vấn đề | Hệ quả | Giải pháp của QNU Events |
|---|---|---|---|
| P1 | Bảng chia sẻ có thể bị **sửa/xóa** trái phép | Mất toàn vẹn dữ liệu tham gia | Dữ liệu trong CSDL quan hệ; `audit_logs` append-only (trigger chặn UPDATE/DELETE) |
| P2 | **Tranh chấp suất cuối**, nhập tay thứ tự chờ | Bán vượt suất, bất công | Giữ suất **nguyên tử** theo `event_pools`, Waiting List FIFO bằng `wait_order` |
| P3 | **Điểm danh hộ**/chụp màn hình QR gửi nhau | Gian lận | QR động đổi **10 giây**, ký HMAC phía máy chủ, grace **3 giây**; GPS server-side; ảnh minh chứng có người duyệt |
| P4 | Lộ lọt dữ liệu cá nhân (ảnh khuôn mặt, GPS) | Rủi ro riêng tư/pháp lý | RBAC theo vai trò **và** phạm vi lớp/đơn vị, kho ảnh riêng tư, retention 150 ngày |
| P5 | Mạng yếu trong hội trường đông | Sinh viên điểm danh hụt | Hàng đợi offline **Store-and-Forward 24h**, máy chủ xác thực lại toàn bộ |
| P6 | Không có quy trình phản hồi khi bị tính vắng | Khiếu nại cảm tính, không truy vết | Khiếu nại **2 vòng** có hạn, người quyết định rõ, audit trước/sau |

### 1.2 Mục tiêu sản phẩm (MVP)

1. **Toàn vẹn đăng ký:** không bao giờ bán vượt bất kỳ quota nào; xử lý đúng tranh chấp suất cuối; Waiting List tự đôn.
2. **Xác thực tham gia đáng tin:** 3 cơ chế điểm danh theo bối cảnh + điểm danh thay có kiểm soát.
3. **Chịu tải đột biến:** 3.000 lượt điểm danh trong ≤ 60 giây (hồ sơ tải P1, [Đề xuất]) mà vẫn đúng bất biến.
4. **Chống gian lận không làm khổ người thật:** tối đa 3 lần thử, idempotent, có đường dự phòng bằng Evidence.
5. **Minh bạch & truy vết:** sinh viên tự tra lịch sử; khiếu nại tối đa 2 vòng; mọi thao tác quan trọng có audit.
6. **Vận hành được bởi nhà trường:** import CSV/Excel có báo lỗi từng dòng; export báo cáo có phân quyền.

---

## 2. Người dùng mục tiêu & Vai trò (5 vai trò — quyết định `D-1`)

Một tài khoản có thể giữ **nhiều vai trò** (bảng `user_role`); mọi quyền đều kèm **phạm vi** (lớp, đơn vị, sự kiện).

| Vai trò (mã) | Ai | Tần suất & ngữ cảnh | Việc cốt lõi | Phạm vi dữ liệu | KHÔNG được làm |
|---|---|---|---|---|---|
| **Sinh viên** `STUDENT` | ~3.000 SV của khoa | Không đều; **đột biến** khi mở đăng ký / mở điểm danh; chủ yếu điện thoại | Tìm & đăng ký sự kiện, hủy đúng hạn, theo dõi Waiting List, điểm danh, nộp minh chứng, xem lịch sử, khiếu nại | **Chỉ dữ liệu của chính mình** | Xem điểm danh/ảnh của người khác; tự sửa trạng thái |
| **Ban cán sự** `CLASS_REPRESENTATIVE` (BCS) | Lớp trưởng/lớp phó | Định kỳ sau sự kiện có Evidence | Duyệt/từ chối ảnh minh chứng (Approve/Reject + lý do ≤ 255 ký tự) | **Chỉ lớp được phân công** (`bcs_class_assignment`) | Xem lớp khác; xử lý khiếu nại |
| **Ban tổ chức** `EVENT_OWNER` | Đoàn trường, Hội SV, BCN khoa, CLB được ủy quyền | Thường xuyên | Tạo/sửa/preview/publish/hủy sự kiện, cấu hình quota & điểm danh, mở/đóng cổng, xuất báo cáo, **giải quyết phúc khảo vòng 2 & đơn `NO_SHOW_WAIVER` (quyết định cuối)**, gỡ chế tài no-show | Sự kiện trong `unit_id` của mình | Quản trị tài khoản; duyệt Evidence |
| **Cố vấn học tập** `CVHT` *(vai trò thứ 5, mới ở V2)* | Giảng viên cố vấn | Theo đợt khi có khiếu nại | Tiếp nhận & quyết định **khiếu nại vòng 1** cho đơn chứng minh có tham gia (hạn 5 ngày lịch; nếu `ACCEPTED` tự động cập nhật `attendances` & gỡ chế tài sự kiện đó + thông báo `EVENT_OWNER`) | Lớp cố vấn (`advisor_class_assignment`) | Duyệt Evidence; xử lý vòng 2 & `NO_SHOW_WAIVER` |
| **Quản trị hệ thống** `SYSTEM_ADMIN` | Đội kỹ thuật | Theo nhu cầu | Cấp/khóa/thu hồi tài khoản & quyền, **import dữ liệu nền**, cấu hình hệ thống, tra audit, giám sát retention | Toàn hệ thống (kỹ thuật) | **Không** duyệt Evidence/Appeal, không là người quyết định nghiệp vụ (`NFR-SEC-002`) |

> **Phân cấp thẩm quyền 3 tầng (`D-2`, `REQ-REV-014`):** BCS (Evidence) → CVHT (Khiếu nại vòng 1) → EVENT_OWNER (Phúc khảo vòng 2 — quyết định cuối). Người ngoài phạm vi nhận `403 FORBIDDEN`.

---

## 3. Nguyên tắc sản phẩm bất biến (áp dụng cho mọi tính năng)

| # | Nguyên tắc | Hệ quả khi xây |
|---|---|---|
| I1 | **Server là nguồn sự thật** (`R9`, `NFR-PERF-008`) | Thời gian, quyền, quota do backend quyết bằng `Clock` máy chủ; không tin `role`/`studentId`/timestamp từ client |
| I2 | **Không xác nhận sai kết quả** (`NFR-SAFE-001`) | UI phân biệt rõ `Registered` ≠ `Waiting List`; `Pending`/`Chờ đồng bộ` ≠ `Accepted` |
| I3 | **Idempotent** | Gửi lại cùng yêu cầu không tạo thêm đăng ký/điểm danh/quyết định/audit |
| I4 | **Role ≠ Data scope** | Mọi truy vấn kiểm tra cả vai trò lẫn phạm vi (lớp/đơn vị/sự kiện), kể cả gọi API trực tiếp |
| I5 | **Lịch sử không bị xóa** | Hủy sự kiện/đăng ký chỉ đổi trạng thái; chỉ xóa `DRAFT` |
| I6 | **Tách trục trạng thái** (`OTH-DATA-002`) | Event / Registration / Attendance / Attempt / Appeal / Offline queue là các trục riêng |
| I7 | **Fail-closed & thông báo chung** | Lỗi xác thực không tiết lộ tài khoản có tồn tại; endpoint chưa khai báo → `denyAll` |
| I8 | **Thu thập tối thiểu** (`NFR-SEC-011`) | Chỉ lấy GPS khi người dùng thực hiện điểm danh GPS; không theo dõi nền |

---

## 4. Tính năng chính (6 nhóm — ánh xạ SRS §3)

Ưu tiên SRS: **tất cả 6 nhóm = Must Have (MVP)**; các nhóm 3.1–3.3 mức *High*.

| # | Nhóm | UC (SRS) | REQ | Tóm tắt | Trạng thái |
|---|---|---|---|---|---|
| F1 | **Xác thực & quản lý tài khoản** | UC001–003 | `REQ-AUTH-001..015` | Đăng nhập MSSV+mật khẩu hoặc Google (email QNU), RBAC đa vai trò, khóa 5 sai/15 phút, thu hồi phiên tức thì, cấp/khóa/thu hồi quyền | Login/logout/me ✅ S1 · Refresh Cookie, khóa brute-force, Google OAuth, quản trị quyền 🔲 S3 |
| F2 | **Quản lý sự kiện & lịch** | UC004–008, UC013 | `REQ-EVT-001..024` | Draft → Preview → Publish → mở/đóng đăng ký & điểm danh → Hủy (kèm lý do); sửa theo chính sách; lịch tuần/tháng; cấu hình audience/quota/điểm danh | Draft/preview/publish/list/detail ✅ S1 · pools, hủy, sửa sau publish, lịch, lifecycle 🔲 S2 |
| F3 | **Đăng ký & Waiting List** | UC009–012, UC014 | `REQ-REG-001..019` | Đăng ký giữ suất nguyên tử, Waiting List FIFO, hủy trước `startAt − 12h`, tự đôn, tái đăng ký, no-show 7 ngày | Đăng ký đơn quota ✅ S1 · pools/waitlist/cancel/promote 🔲 S2 · no-show job 🔲 S3 |
| F4 | **Điểm danh đa cơ chế & offline** | UC015–019 | `REQ-ATT-001..024` | Dynamic QR, GPS (+cờ Suspicious), Evidence, Proxy Attendance, hàng đợi offline & sync, giới hạn 3 lần thử, 1 attendance hợp lệ/(SV, sự kiện) | QR + attempts + idempotency ✅ S1 · GPS, Evidence, Proxy 🔲 S2 · Offline sync 🔲 S3 |
| F5 | **Duyệt minh chứng, lịch sử & khiếu nại** | UC020–024 | `REQ-REV-001..021` | BCS duyệt Evidence; SV tra lịch sử; khiếu nại 2 vòng (CVHT → EVENT_OWNER) | Lịch sử cơ bản ✅ S1 · duyệt Evidence, khiếu nại 🔲 S2 |
| F6 | **Dữ liệu nền, báo cáo & kiểm toán** | UC025–029 | `REQ-DATA-001..021` | Import SV/Khoa/Ngành/Lớp CSV-Excel, export báo cáo, tra audit, retention Evidence 150 ngày | Audit ghi ✅ S1 · import 🔲 S2 · export, retention, UI audit 🔲 S3 |

> UC007 (lịch) và UC026 (import Khoa/Ngành/Lớp) **chưa có Story Jira riêng** theo `traceability-matrix.md` — cần tạo Story khi lập kế hoạch Sprint.

---

## 5. User Stories & Tiêu chí chấp nhận

> ID `US-xx` do tài liệu này đặt để tham chiếu nội bộ; ánh xạ UC/REQ là nguồn gốc. Tiêu chí viết dạng *Given/When/Then* rút gọn, lấy từ SRS và `quota-rules.md`.

### 5.1 Xác thực & tài khoản (F1)

| ID | Là… | Tôi muốn… | Để… | Tiêu chí chấp nhận chính | UC / REQ |
|---|---|---|---|---|---|
| US-01 | Người dùng | đăng nhập bằng MSSV/username + mật khẩu | vào đúng chức năng theo vai trò | Mã đăng nhập 5–50 ký tự `[A-Za-z0-9._]`, trim; mật khẩu 8–64; sai → thông báo chung `INVALID_CREDENTIALS`; thành công → tạo `auth_session`, nạp roles + phạm vi | UC001 · AUTH-001/003/004/005/014 |
| US-02 | Người dùng | đăng nhập bằng Google email trường | khỏi nhớ mật khẩu | Xác minh token Google (JWKS, `email_verified=true`); domain **khớp chính xác** `APP_GOOGLE_ALLOWED_DOMAINS=st.qnu.edu.vn,qnu.edu.vn` (cấm `endsWith`); chỉ liên kết tài khoản **đã cấp trước**; email ngoài → `OAUTH_DOMAIN_NOT_ALLOWED`; chưa cấp → `OAUTH_ACCOUNT_NOT_PROVISIONED`; xung đột `google_sub` → `OAUTH_IDENTITY_MISMATCH` | UC001 · AUTH-002 |
| US-03 | Hệ thống | khóa tạm khi nhập sai nhiều lần | chống dò mật khẩu | 5 lần sai liên tiếp → khóa đăng nhập **15 phút** + audit cảnh báo; thông báo không tiết lộ tồn tại tài khoản; sai mật khẩu trên tài khoản `LOCKED` vẫn trả `401 INVALID_CREDENTIALS` (`A-AUTH-03`) | UC001 · AUTH-015 |
| US-04 | Người dùng | "Lưu đăng nhập" & đăng xuất | tiện lợi nhưng an toàn | Refresh Token 7 ngày cookie `HttpOnly; Secure; SameSite=Lax` + CSRF, tối đa **5 phiên/user**; logout thu hồi phiên, request sau bị từ chối | UC003 · AUTH-007/008 |
| US-05 | Sinh viên mới | nhận mật khẩu tạm & bắt buộc đổi lần đầu | tài khoản an toàn | CSV cấp mật khẩu tạm ngẫu nhiên/activation token dùng 1 lần + `must_change_password=true`; quên mật khẩu qua email QNU | `D-10`, `QE-73` |
| US-06 | System Admin | cấp / khóa / mở khóa / thu hồi quyền Admin, gắn đơn vị | kiểm soát người quản trị | Chọn `target_user_id`, `action ∈ {GRANT_ADMIN, LOCK, REVOKE_ADMIN}`, `unit_id` khi cấp; **kèm lý do + audit**; hiệu lực tức thì trên cả phiên cũ (`auth_version`); thu hồi không tự khôi phục khi đăng nhập lại | UC002 · AUTH-009..013 |

### 5.2 Sự kiện (F2)

| ID | Là… | Tôi muốn… | Tiêu chí chấp nhận chính | UC / REQ |
|---|---|---|---|---|
| US-07 | Event Owner | tạo sự kiện **Draft** | Tên **3–255 ký tự** *(đã chốt chuẩn hóa tiền Sprint 2, `A-EVT-05`)*, thời gian bắt đầu < kết thúc & ở tương lai, địa điểm, audience, `quota_total`, hạn đăng ký, cơ chế điểm danh, loại hoạt động (chọn từ 8 danh mục `activity_category`) & điểm; trường tùy chọn (banner, phí, đơn vị hiển thị, điều kiện) có thể trống; Draft **không hiện** với sinh viên | UC004 · EVT-001..004 |
| US-08 | Event Owner | cấu hình audience + **quota nhiều tầng** | `Σ capacity ≤ quota_total`; mỗi pool `capacity ≥ 1`; `1 seat = 1 pool`; pool `is_mandatory` ⇒ `allow_overflow=false`; `scopeRef` LOP phải tồn tại trong `org_class` (case C7) → sai thì `400 VALIDATION_FAILED` | UC013 · EVT-005/006 |
| US-09 | Event Owner | chọn cơ chế điểm danh | QR: chu kỳ 10s/grace 3s mặc định; GPS: tâm + bán kính **10–500 m (mặc định 50 m)** + cửa sổ; Evidence: bắt buộc `evidence_deadline ≥ attendance_close_at` (mặc định +24h) trước khi publish | UC013 · EVT-007..010 |
| US-10 | Event Owner | **Xem trước** rồi xuất bản | Chỉ publish khi đã preview **đúng phiên bản hiện tại** (`PREVIEW_REQUIRED`/`PREVIEW_OUTDATED`); publish lặp trả trạng thái hiện tại; không có duyệt cấp 2 | UC004 · EVT-011..013, 022 |
| US-11 | Event Owner | sửa sự kiện đã publish theo chính sách | Có đăng ký: chỉ sửa `title`, `description` và **tăng/giảm** `quota_total`/capacity (≥ `used`, `Σ ≤ total`; tăng sức chứa ⇒ auto-promote cùng giao dịch); cấm đổi giờ/địa điểm/audience (`409 VERSION_CONFLICT`); lệch `version` → từ chối, không ghi đè âm thầm | UC005 · EVT-014 · `A-EVT-01` |
| US-12 | Event Owner | mở/đóng đăng ký & điểm danh | `OPEN_REG/CLOSE_REG/OPEN_ATT/CLOSE_ATT/AUTO_ATT` (`OPEN_ATT`/`AUTO_ATT` chỉ hợp lệ trong `[attendance_open_at, attendance_close_at]`, không nới mốc +24h); đóng không xóa Registered/Waiting List/Accepted/Pending; lặp lại trả trạng thái hiện tại | UC008 · EVT-016..019 · `A-EVT-04` |
| US-13 | Event Owner | **hủy** sự kiện | Lý do bắt buộc **10–500 ký tự** + xác nhận; → `CANCELLED`, đóng 2 cổng, thông báo SV `REGISTERED`/`WAITING_LIST`, **không phạt no-show**, giữ lịch sử | UC008 · EVT-020/024 |
| US-14 | Event Owner | xóa **Draft** chưa có đăng ký | Có hộp xác nhận; trạng thái khác không xóa (`PUBLISHED` → hủy) | UC006 · EVT-015 |
| US-15 | Mọi người dùng đã đăng nhập | xem lịch tuần/tháng | Lọc theo phạm vi: STUDENT thấy `PUBLISHED` đúng lớp; EVENT_OWNER thấy sự kiện mình quản lý; CVHT thấy các lớp phụ trách; sự kiện đã hủy được đánh dấu, không có nút đăng ký | UC007 · EVT-021 |

### 5.3 Đăng ký & Waiting List (F3)

| ID | Là… | Tôi muốn… | Tiêu chí chấp nhận chính | UC / REQ |
|---|---|---|---|---|
| US-16 | Sinh viên | tìm kiếm & lọc sự kiện, xem chi tiết | Chỉ thấy `PUBLISHED` đúng phạm vi; Draft/ngoài lớp → `404`; không kết quả → thông báo "không có sự kiện phù hợp"; chi tiết hiển thị quota, trạng thái cá nhân, `eligible` | UC009 · REG-001..003 |
| US-17 | Sinh viên | **đăng ký** | Máy chủ kiểm tra lại: Published, hạn đăng ký, audience, no-show ban, **mọi quota**; còn suất → `REGISTERED`; hết suất → `WAITING_LIST` (có thứ tự, **không** trả 409 cho SV hợp lệ); tranh suất cuối ⇒ đúng 1 `REGISTERED`; đăng ký lặp ⇒ trả bản ghi hiện có (`alreadyRegistered`) | UC010 · REG-004..010 |
| US-18 | Sinh viên | xem trạng thái & thứ tự chờ | Phân biệt rõ Waiting List với Registered; hiển thị thứ tự | UC012 · REG-011 |
| US-19 | Sinh viên | **hủy** đăng ký | `REGISTERED`: chỉ khi `now < startAt − 12h` (đúng mốc ⇒ bị chặn `409 CANCELLATION_CUTOFF_PASSED`); hoàn suất về **đúng pool**; `WAITING_LIST`: **miễn mốc 12h**, rút khỏi hàng chờ, không chạm quota; `CANCELLED` được **đăng ký lại** nếu còn hạn & không bị ban | UC011 · REG-012..014 · `D-5` |
| US-20 | Hệ thống | tự **đôn** Waiting List | Khi có suất giải phóng ở pool X: lấy đầu hàng chờ X (`wait_order ASC`, `FOR UPDATE SKIP LOCKED`), re-check điều kiện (ACTIVE, không bị ban, đúng scope), không đủ điều kiện ⇒ bỏ qua + audit, lấy người kế; tiếp tục đôn sau `registration_deadline` miễn trước `startAt − 12h` & sự kiện chưa hủy; 2 lệnh hủy song song không đôn trùng | UC011 · REG-015/016 · `D-4`,`D-5` |
| US-21 | Hệ thống | **no-show**: cấm đăng ký 7 ngày | Job chạy sau `MAX(attendance_close_at + 24h, COALESCE(evidence_deadline, attendance_close_at))`; chỉ áp cho `REGISTERED` không có attendance hợp lệ; **miễn**: sự kiện hủy, Waiting List chưa đôn, đã hủy hợp lệ, có Evidence `PENDING`, có Appeal vòng 1 đang mở; ban chồng nhau lấy `MAX(current, now + 7 ngày)`; đăng ký khi bị ban → `403 STUDENT_PENALIZED` kèm thời điểm hết hạn | UC014 · REG-017..019 · `D-9` |

### 5.4 Điểm danh (F4)

| ID | Là… | Tôi muốn… | Tiêu chí chấp nhận chính | UC / REQ |
|---|---|---|---|---|
| US-22 | Sinh viên | điểm danh bằng **QR động** | Token `qr1.<eventId>.<epoch>.<sig>`; hợp lệ trong `epoch` hiện tại + grace 3s; sai chữ ký/sự kiện/hết hạn/tương lai → lỗi `QR_*` (422, `counted=true`); **không** cần quyền GPS; header `Idempotency-Key` bắt buộc | UC015 · ATT-002..004 |
| US-23 | Sinh viên | điểm danh bằng **GPS** | Máy chủ tính khoảng cách Haversine tới tâm; `≤ allowed_radius_meters` mới `ACCEPTED`; từ chối quyền vị trí/không lấy được GPS/ngoài bán kính (`422 GPS_OUT_OF_RANGE`) ⇒ không ghi Accepted; tín hiệu đáng ngờ ⇒ cờ `Suspicious`, **không tự Reject** | UC016 · ATT-005..007 |
| US-24 | Sinh viên | nộp **ảnh minh chứng** | JPEG/PNG, **< 5 MB**, kiểm tra magic bytes (không tin phần mở rộng/MIME client); thành công ⇒ `PENDING` (không bao giờ tự `ACCEPTED`); sai ⇒ `422 INVALID_EVIDENCE_FILE` (không tạo Pending, không trừ lượt) | UC017 · ATT-008..011 |
| US-25 | Sinh viên (B) | **điểm danh thay** cho bạn (A) khi hỏng/quên thiết bị | Chỉ qua Evidence; hồ sơ ghi rõ A, B (`submitted_by`, `is_proxy`), ảnh thể hiện **khuôn mặt cả hai**; gắn nhãn Proxy Attendance; luôn `PENDING` chờ BCS | UC017 · ATT-012/013 |
| US-26 | Sinh viên | điểm danh khi **mất mạng** | Lưu mục offline bền vững (IndexedDB) gắn đúng tài khoản + sự kiện, hiện "Chờ đồng bộ" **chỉ khi lưu thành công**; có mạng ⇒ tự gửi; máy chủ verify lại HMAC/epoch/Haversine; quá `attendance_close_at + 24h` ⇒ `422 OFFLINE_SYNC_WINDOW_EXPIRED`; **cấm Offline Prefetch** (không tải trước token) | UC019 · ATT-014..020 · `D-6` |
| US-27 | Hệ thống | **giới hạn lần thử & chống trùng** | Tối đa **3** lượt thất bại tính phí (`counted=true`) dùng chung `DYNAMIC_QR/GPS/OFFLINE_QR/OFFLINE_GPS`; lần 4 ⇒ `409 ATTEMPT_LIMIT_REACHED` (`counted=false`); Evidence tách riêng; QR/GPS `ACCEPTED` ghi đè Evidence `PENDING` thành `REJECTED (SUPERSEDED_BY_ACCEPTED)`; tối đa 1 `ACCEPTED`/(SV, sự kiện); gửi lại cùng key ⇒ trả kết quả đã lưu | UC018 · ATT-021..024 · `D-7` |
| US-28 | Event Owner | hiển thị **QR động** trên màn hình lớn | Trang `/events/:id/qr` chỉ cho Owner, token đổi 10s, đồng bộ `serverTime` | UC015 · ATT-002 |

### 5.5 Duyệt, lịch sử, khiếu nại (F5)

| ID | Là… | Tôi muốn… | Tiêu chí chấp nhận chính | UC / REQ |
|---|---|---|---|---|
| US-29 | BCS | duyệt/từ chối Evidence của lớp | Thấy họ tên SV, sự kiện, ảnh, thời điểm nộp; Approve → `ACCEPTED`; Reject bắt buộc lý do **≤ 255 ký tự**; chỉ lớp được giao; nhiều người duyệt đồng thời ⇒ chỉ 1 quyết định có hiệu lực; không ghi đè hồ sơ đã quyết | UC020 · REV-001..007 |
| US-30 | Sinh viên | xem **lịch sử** của mình | Hiển thị riêng **trạng thái đăng ký** và **trạng thái điểm danh**; `Pending`/`Chờ đồng bộ` không bao giờ hiện như Accepted; có lý do bị từ chối; phân trang & bộ lọc | UC021 · REV-008/009 |
| US-31 | Sinh viên | gửi **khiếu nại vòng 1** | Lý do bắt buộc + minh chứng bổ sung tùy chọn; hạn **5 ngày lịch** từ `T0` (`reviewed_at` / `attendance_close_at` / thời điểm no-show); đơn chứng minh có tham gia tới **CVHT** lớp; đơn `NO_SHOW_WAIVER` tuyến thẳng **EVENT_OWNER** (`A-REV-02`) | UC022 · REV-010/011/014 |
| US-32 | Sinh viên | gửi **phúc khảo vòng 2** | Chỉ khi vòng 1 đã do **CVHT** quyết định, chưa có vòng 2 (cấm escalate `NO_SHOW_WAIVER`), còn hạn **3 ngày lịch**; trần tổng **30 ngày** từ `T0` (23:59:59 GMT+7) | UC023 · REV-012 |
| US-33 | CVHT / Event Owner | quyết định khiếu nại | Xem được sự kiện/đăng ký/điểm danh/minh chứng/lịch sử liên quan; CVHT chấp nhận đơn có tham gia ⇒ attendance → `ACCEPTED` + tự động gỡ `student_restrictions` sự kiện đó + thông báo `EVENT_OWNER`; `NO_SHOW_WAIVER` tuyến thẳng `EVENT_OWNER` (`round=1`); commit nhất quán hoặc rollback; lặp lại trả kết quả cũ; **quá SLA chỉ cảnh báo, không tự duyệt/từ chối** | UC024 · REV-015..021 · `D-9` · `A-REV-02` |

### 5.6 Dữ liệu nền, báo cáo, kiểm toán (F6)

| ID | Là… | Tôi muốn… | Tiêu chí chấp nhận chính | UC / REQ |
|---|---|---|---|---|
| US-34 | System Admin | **import** SV/Khoa/Ngành/Lớp từ CSV/Excel | Chỉ SYSTEM_ADMIN; tệp sai cấu trúc ⇒ từ chối cả tệp; lỗi từng dòng (số dòng, trường, lý do) vẫn nhập dòng hợp lệ; báo tổng/thành công/lỗi; import lại phân biệt tạo mới/cập nhật/không đổi/lỗi; MSSV giữ số 0 đầu; `allowClassTransfer=false` mặc định | UC025/026 · DATA-001..010 |
| US-35 | Event Owner / Admin | **export** hoạt động & attendance | Chỉ sự kiện thuộc phạm vi; lọc ở máy chủ; số dòng khớp; tối thiểu MSSV, sự kiện, trạng thái đăng ký, trạng thái attendance, thời gian, điểm; CSV UTF-8; chống CSV/Excel formula injection; **không** chứa ảnh/URL Evidence | UC027 · DATA-011..015 |
| US-36 | System Admin | **tra audit** | Chỉ SYSTEM_ADMIN; ghi ai/làm gì/đối tượng/lúc nào/kết quả + before/after cho thao tác quyết định; không sửa/xóa | UC028 · DATA-016/017 |
| US-37 | Hệ thống | **retention Evidence 150 ngày** | Tính từ `events.end_at`; loại trừ hồ sơ có Appeal mở; **backup + đọc lại xác minh** trước khi xóa bản online; backup lỗi ⇒ giữ bản online, ghi lỗi, chạy lại không mất dữ liệu; giữ nguyên `attendances` & `audit_logs` | UC029 · DATA-019..021 · `D-8` |

---

## 6. Ma trận phân quyền chức năng (tóm tắt)

| Chức năng | STUDENT | BCS | EVENT_OWNER | CVHT | SYSTEM_ADMIN |
|---|:-:|:-:|:-:|:-:|:-:|
| Đăng nhập / đăng xuất / xem `me` | ✔ | ✔ | ✔ | ✔ | ✔ |
| Xem sự kiện `PUBLISHED` đúng lớp | ✔ | ✔ | — | — | — |
| Tạo/sửa/preview/publish/hủy/xóa-Draft sự kiện | — | — | ✔ (đơn vị mình) | — | — |
| Hiển thị QR động | — | — | ✔ | — | — |
| Đăng ký / hủy / xem hàng chờ | ✔ | ✔ (với tư cách SV) | — | — | — |
| Điểm danh QR/GPS/Evidence/Offline | ✔ | ✔ (với tư cách SV) | — | — | — |
| Duyệt Evidence | — | ✔ (lớp được giao) | — | — | — |
| Khiếu nại vòng 1 — nộp | ✔ | ✔ | — | — | — |
| Khiếu nại vòng 1 — quyết định | — | — | — | ✔ (lớp cố vấn) | — |
| Phúc khảo vòng 2 — quyết định; gỡ no-show | — | — | ✔ | — | — |
| Export báo cáo | — | — | ✔ (sự kiện mình) | — | ✔ |
| Import dữ liệu nền; cấp/khóa/thu hồi quyền; tra audit | — | — | — | — | ✔ |

> Một người có thể là SV **và** BCS (nhiều dòng trong `user_role`). `[Assumption]` UI cần cơ chế chuyển vai trò — Figma hiện chưa có (xem [04](04-ui-ux-design-brief.md) §9).

---

## 7. Hằng số & quy tắc nghiệp vụ bắt buộc

> Nguồn: SRS v1.1, `decisions.md`, `quota-rules.md`, `error-codes.md`. **Không đổi** nếu chưa có quyết định mới được duyệt.

| Nhóm | Hằng số | Giá trị | Nguồn |
|---|---|---|---|
| **QR** | Chu kỳ đổi mã (`QR_EPOCH_SECONDS`) / grace (`QR_GRACE_PERIOD_SECONDS`) | **10 s / 3 s** (token sống ≤ 13 s) | `REQ-EVT-008`, RFC-004 |
| **Attempts** | Số lần thử thất bại tối đa (kênh tự động) | **3** (1 + 2 retry); lần 4 → `409 ATTEMPT_LIMIT_REACHED` | `REQ-ATT-021` |
| **Hủy đăng ký** | Mốc chặn hủy `REGISTERED` | `now ≥ startAt − 12h` ⇒ `409 CANCELLATION_CUTOFF_PASSED` (Waiting List được miễn) | `REQ-REG-012` |
| **No-show** | Thời hạn cấm đăng ký | **7 ngày**; chồng ban lấy `MAX` | `REQ-REG-017`, `D-9` |
| **GPS** | Bán kính theo sự kiện | **10–500 m, mặc định 50 m** | `REQ-EVT-009`, `D-7` |
| **Evidence file** | Định dạng / dung lượng | JPEG, PNG / **< 5 MB (5.242.880 byte)**, magic bytes | `REQ-ATT-009` |
| **Evidence deadline** | `evidence_deadline` | `≥ attendance_close_at`, mặc định **+24 h** | `A-03` |
| **Offline** | Cửa sổ đồng bộ | **24 h** sau `attendance_close_at` (`OFFLINE_SYNC_MAX_WINDOW`) | `D-6` |
| **Retention** | Evidence online | **150 ngày** từ `events.end_at` (+ ngoại lệ Appeal mở, backup verified) | `REQ-DATA-019`, `D-8` |
| **Khiếu nại** | Vòng 1 / Vòng 2 / trần | **5 / 3 / 30 ngày lịch** (từ `T0`; trần 23:59:59 GMT+7) | `REQ-REV-014`, `D-2`, `D-9` |
| **Hủy sự kiện** | Độ dài lý do | **10–500 ký tự** | `REQ-EVT-024` |
| **Reject Evidence** | Độ dài lý do | **1–255 ký tự** | `REQ-REV-004` |
| **Đăng nhập** | Mã đăng nhập / mật khẩu / khóa | 5–50 ký tự `[A-Za-z0-9._]` · 8–64 ký tự · **5 sai ⇒ khóa 15 phút** | `REQ-AUTH-014/015` |
| **Phiên** | Access (S1) / Refresh "Lưu đăng nhập" / tối đa phiên | **8 h** (S1, `28800s`) · **7 ngày** cookie HttpOnly · **5 phiên/user** | `A-01`, `D-10` |
| **Google** | Allowlist domain | `st.qnu.edu.vn,qnu.edu.vn` (khớp chính xác) | `D-10` |
| **Waiting List** | Thứ tự | `events.next_wait_order → registrations.wait_order` (FIFO, không hòa) | `D-4` |
| **Múi giờ** | Lưu / hiển thị | UTC (`timestamptz`) / `Asia/Ho_Chi_Minh` | `OTH-I18N-002` |

---

## 8. Chỉ số thành công (Success Metrics)

> SRS đánh dấu các ngưỡng hiệu năng là **[Đề xuất]**, **chưa phải cam kết** hoặc kết quả đo; chỉ chuyển thành "đạt nghiệm thu" sau khi chốt tại `TBD-NFR-01..05` và có bằng chứng chạy thật (`R1`).

| Nhóm | Chỉ số | Mục tiêu | Trạng thái | Cách đo |
|---|---|---|---|---|
| **Đúng đắn** | Vi phạm bất biến (vượt quota, attendance `ACCEPTED` trùng, Pending bị nhận nhầm Accepted) | **0** | Bắt buộc (`NFR-QUAL-001`) | Kiểm thử tranh suất cuối, duyệt đồng thời, retry, version conflict |
| **Phân quyền** | Trường hợp đọc/ghi trái quyền trong bộ test phủ định | **0** | Bắt buộc (`NFR-SEC-002`) | Test phủ định theo vai trò × phạm vi × đường dẫn trực tiếp |
| **Tải P1** | 3.000 SV Registered gửi 1 yêu cầu QR/GPS hợp lệ trong 60 s (TB 50 req/s, đỉnh 100 req/s × 10 s) + 100 phiên đọc | Lỗi kỹ thuật (5xx/timeout/429 nội bộ) ≤ **1%** | [Đề xuất] `NFR-PERF-001` | JMeter (`QE-46`) |
| **Độ trễ API** | tra cứu/đăng ký/QR-GPS | p95 ≤ **2 s**, p99 ≤ **5 s** | [Đề xuất] `NFR-PERF-002` | Số liệu từ máy chủ, báo mọi mẫu |
| **UI** | Hiển thị kết quả danh sách/chi tiết/đăng ký/điểm danh | ≥ 95% trong **3 s** | [Đề xuất] `NFR-PERF-003` | Đo trên thiết bị tham chiếu |
| **Upload Evidence (P2)** | 20 upload đồng thời × 2 MB | ≥ 95% nhận kết quả ≤ **15 s** | [Đề xuất] `NFR-PERF-004` | Tách thời gian truyền/xử lý |
| **Import/Export (P3)** | 3.000 dòng | Import ≤ **60 s**, export ≤ **30 s** | [Đề xuất] `NFR-PERF-005` | CSV & Excel, có dòng lỗi + tiếng Việt |
| **Offline** | Lưu hàng đợi / bắt đầu sync | ≥ 95% ≤ **1 s** / ≤ **10 s** | [Đề xuất] `NFR-PERF-006` | Mô phỏng mất mạng, đóng/mở app |
| **Sẵn sàng** | Uptime tháng | ≥ **99,5%** | [Đề xuất] `NFR-QUAL-003` | Giám sát bên ngoài |
| **Phục hồi** | RPO / RTO | ≤ **15 phút** / ≤ **4 giờ** | [Đề xuất] `NFR-QUAL-004` | Diễn tập restore |
| **Dễ dùng** | ≥ 90% của ≥ 10 SV lần đầu hoàn thành mỗi tác vụ (tìm → đăng ký → xem trạng thái → gửi Evidence) trong **3 phút** | — | [Đề xuất] `NFR-QUAL-005` | Usability test |
| **Tiếp cận** | Luồng cốt lõi dùng được bằng bàn phím, ở 320 px, trạng thái không chỉ bằng màu | Đạt | Bắt buộc (`NFR-QUAL-006`) | Rà soát thủ công + test |

---

## 9. Phạm vi MVP

### 9.1 Trong phạm vi (In scope)

- 6 nhóm F1–F6 ở §4, 29 use case (UC001–UC029), 5 vai trò.
- 3 cơ chế điểm danh + Proxy Attendance + Offline Store-and-Forward 24h.
- Khiếu nại 2 vòng; no-show 7 ngày; Waiting List; quota nhiều tầng.
- Import/Export CSV-Excel; audit; retention Evidence.
- Thông báo **trong ứng dụng** + `outbox_events` (kênh ngoài ứng dụng chưa chốt — `TBD-NFR-05`).

### 9.2 Ngoài phạm vi phiên bản 1 (Features NOT included in v1)

| # | Hạng mục | Lý do / Ghi chú |
|---|---|---|
| X1 | Tính **tổng điểm rèn luyện** & chốt điểm cuối kỳ | Chỉ lưu `activity_type`, `activity_points` để chuẩn bị ánh xạ về sau (`OTH-INT-001`) |
| X2 | **API 2 chiều** với hệ thống đào tạo/CTSV | Chưa được cấp quyền; chỉ CSV/Excel một chiều |
| X3 | Chữ ký số, **nhận diện khuôn mặt**, AI Agent | Future Roadmap |
| X4 | **Chuyển lớp/khoa** sau nhập học | Cấu trúc Khoa→Ngành→Lớp coi là ổn định; `allowClassTransfer=false` |
| X5 | Phê duyệt **cấp 2** trước khi publish sự kiện | `REQ-EVT-013` — không có trong MVP |
| X6 | Khen thưởng/kỷ luật ngoài điểm danh | Ngoài miền bài toán |
| X7 | Microservices, Redis, Kafka, SDK bản đồ | Modular Monolith + PostgreSQL 17 là đủ cho 3.000 SV (`ARCH-A01`) |
| X8 | **Offline Prefetch** (tải trước token QR) | Cấm tuyệt đối (`D-6`) |
| X9 | Mở rộng toàn trường | Chỉ sau thử tải (`QE-46`) |
| X10 | Thanh toán/phí | `phí tham gia` chỉ là thông tin hiển thị, **không** có luồng thanh toán |

---

## 10. Giả định, mâu thuẫn tài liệu & điểm mở

### 10.1 Giả định của tài liệu này `[Assumption — chưa duyệt, R11]`

| ID | Giả định | Lý do | Tác động nếu sai |
|---|---|---|---|
| AS-01 | Mã `US-xx` ở §5 là ID nội bộ của bộ tài liệu này, **không** trùng `US 1.1–5.x` trong Proposal/Jira | Proposal/Backlog dùng mã khác chưa đối chiếu hết | Đổi mã khi đồng bộ Jira |
| AS-02 | Thông báo MVP = **thông báo trong ứng dụng** qua bảng `notifications` (`GET/PATCH /api/v1/me/notifications*`) nhận đẩy từ `outbox_events`; kênh ngoài (Email/Push) còn giữ ở `TBD-NFR-05` | Đã chốt & dựng ở `QE-101` (Sprint 2) — chỉ `A0` tạo migration (`R6`) | `APPROVED (30/11/2026)` |
| AS-03 | Màn hình lịch (UC007) là một trang riêng `/calendar` dùng chung component lịch (`QE-105`) | SRS chỉ nêu "tuần/tháng", không rõ UI | Điều chỉnh khi có Figma |
| AS-04 | Người nhiều vai trò dùng **bộ chuyển vai trò** trên shell (`QE-102`) | Figma chưa có (ghi nhận trong `mvp-architecture-and-boundaries.md` §3.3) | Thay đổi điều hướng |
| AS-05 | Export Excel dùng Apache POI; cột/thứ tự chốt ở `QE-63` (S3) | `TBD-DATA-02` còn Open | Đổi mẫu tệp |

### 10.2 Mâu thuẫn đã chuẩn hóa (`SRS v1.2`, `30/11/2026`)

| # | Mâu thuẫn | Nguồn | Trạng thái xử lý |
|---|---|---|---|
| C-1 | Tên sự kiện: SRS cũ 5–255 vs Sprint 1 `3–200` | `sprint1-contract.md`, `erd.md` vs `SRS` | **Đã chốt `3–255`** (`A-EVT-05`: `V2` mở `varchar(255)` ở `QE-101`, `EventUpsert`/FE mở tại `QE-12`) |
| C-2 | Thời gian sự kiện "ở tương lai" (UC004) vs preview/test với dữ liệu mẫu | SRS | Server kiểm tra khi tạo/sửa `DRAFT`, giữ nguyên hành vi hiện có |
| C-3 | SRS "Admin/Event Owner" gộp tên; code/DB dùng `EVENT_OWNER`, `SYSTEM_ADMIN` tách biệt | SRS vs V1 | Dùng mã vai trò trong code, ghi chú thuật ngữ |
| C-4 | `EventUpsert.attendanceMethod` ở Sprint 1 chỉ `"DYNAMIC_QR"` | `sprint1-contract.md` vs [`sprint2-contract.md`](../api/sprint2-contract.md) | Mở rộng enum `GPS`, `EVIDENCE` trong `sprint2-contract.md` (`QE-12` / `QE-55` / `QE-42`) |

### 10.3 Điểm mở còn giữ (SRS Appendix C — không tự quyết)

`Q-AUTH-03` (Google Cloud Console/ClientID cho staging/prod) · `TBD-ATT-03` (ngưỡng accuracy/vận tốc cờ Suspicious khi chạy thực địa) · `TBD-DATA-02` (cột/bộ lọc export Excel — `QE-63`) · `TBD-NFR-01..05` (phê duyệt hồ sơ tải, ngưỡng, uptime, ma trận thiết bị, kênh thông báo) · `TBD-SEC-01/03/04` (thuật toán băm & TLS, **nghĩa vụ dữ liệu cá nhân — Luật 91/2025/QH15 & NĐ 356/2025/NĐ-CP**, MFA quản trị, cổng bảo mật) · `TBD-OTH-01` (dung lượng, giấy phép thành phần).

> ⚠️ **Trước khi dùng dữ liệu cá nhân thật** (ảnh khuôn mặt, GPS, MSSV) phải hoàn tất `TBD-SEC-03` (rà soát pháp lý/chính sách nhà trường). Không được tuyên bố đã tuân thủ/đã chứng nhận khi chưa có bằng chứng.

---

## 11. Lộ trình bản phát hành

| Mốc | Thời gian | Nội dung chính | Trạng thái |
|---|---|---|---|
| **Sprint 1** | đến 20/11/2026 | Lát cắt dọc nền: auth JWT, event CRUD/preview/publish, đăng ký atomic, QR động, `/history`, audit | ✅ DONE (42/42 item, 100 SP, đóng 30/11) |
| **Sprint 2** (`42`) | 23/11 → 06/12/2026 · 20 Stories · 89 SP | V2/Outbox/Notifications, RBAC 5 roles (`QE-30`), Quota pools, Waiting List, hủy+đôn, GPS, Evidence, Proxy, BCS duyệt, khiếu nại 2 vòng, Import SV & tổ chức, lifecycle | 🔲 Đang chạy |
| **Sprint 3** (`43`) | 07/12 → 20/12/2026 · 18 Stories · 78 SP | Offline & Sync, No-show, Google OAuth + quản trị tài khoản, Lịch tuần/tháng, Export, Audit Logs UI, Retention, tải cao, Staging/CI-CD | 🔲 Kế hoạch |

Chi tiết tác vụ, phụ thuộc và Definition of Done: [06 · Implementation Plan](06-implementation-plan.md).
