# Chính sách Phân quyền RBAC 5 Vai trò & Kiểm soát Truy cập Dữ liệu (`QE-110`)

> Tài liệu chuẩn hóa cho Jira `QE-30` / `QE-110` (thay thế phần thiết kế của `QE-7` đã gộp), đồng bộ với `V2__sprint2_core_extensions.sql` (`ck_user_role_valid`) và [`auth-and-session-lifecycle.md`](./auth-and-session-lifecycle.md).

---

## 1. Danh mục 5 Vai trò Hệ thống (`user_role`)

| Vai trò (`role`) | Đối tượng | Phạm vi dữ liệu mặc định | Seed demo (`DemoDataSeeder`) |
|---|---|---|---|
| `STUDENT` | Sinh viên | Chỉ dữ liệu cá nhân (`owner = self.userId`): đăng ký, check-in, minh chứng, lịch sử, khiếu nại | `sv001`, `sv002` (`K49CNTT1`), `sv003` (`K49CNTT2`) |
| `CLASS_REPRESENTATIVE` | Ban cán sự lớp (BCS) | Quyền của `STUDENT` + phạm vi lớp được phân công (`class_rep_assignment` / `classId`) cho duyệt minh chứng vòng 1 và theo dõi điểm danh lớp | *(gán qua admin / phân công lớp)* |
| `CVHT` | Cố vấn học tập | Phạm vi lớp được phân công (`classId` / `advisor_assignment`): xem tiến độ tham gia, xác nhận/xử lý vòng 2 khiếu nại và tổng hợp điểm rèn luyện lớp phụ trách | `cvht01` (`K49CNTT1`) |
| `EVENT_OWNER` | Chủ sự kiện / BTC | Chỉ sự kiện do mình tạo hoặc được ủy quyền (`event.owner_user_id = self.userId` hoặc bảng ủy quyền đơn vị `unit_id`) | `owner01`, `owner02` |
| `SYSTEM_ADMIN` | Quản trị hệ thống | Quản trị tài khoản, gán vai trò, phân công lớp, cấu hình hệ thống, xem Audit Log & xử lý leo thang | `admin01` |

---

## 2. Ma trận Kiểm soát Truy cập Tài nguyên (Resource Access Matrix)

| Tài nguyên / Hành động | `STUDENT` | `CLASS_REPRESENTATIVE` | `CVHT` | `EVENT_OWNER` | `SYSTEM_ADMIN` |
|---|---|---|---|---|---|
| `POST /api/v1/auth/login`, `refresh`, `logout`, `logout-all`, `GET /me` | Own session | Own session | Own session | Own session | Own session |
| Xem danh sách & chi tiết sự kiện công khai | Allow (ẩn tọa độ GPS chính xác) | Allow (ẩn tọa độ GPS chính xác) | Allow (ẩn tọa độ GPS chính xác) | Allow (hiện GPS nếu là owner sự kiện) | Allow |
| Tạo / Sửa / Xuất bản / Kết thúc / Điểm danh sự kiện | Deny (`403`) | Deny (`403`) | Deny (`403`) | Own events only | Allow |
| Đăng ký / Hủy giữ chỗ / Check-in QR & GPS | Allow | Allow | Deny (`403`) | Deny (`403`) | Deny (`403`) |
| Nộp minh chứng & Khiếu nại cá nhân | Allow (own) | Allow (own) | Deny (`403`) | Deny (`403`) | Deny (`403`) |
| Duyệt minh chứng / Xem tổng hợp theo lớp | Deny (`403`) | Assigned class (vòng 1) | Assigned class (giám sát & vòng 2) | Event attendees only | Allow |
| Quản trị User, Role, Gán lớp BCS/CVHT, Audit Log | Deny (`403`) | Deny (`403`) | Deny (`403`) | Deny (`403`) | Allow |

---

## 3. Nguyên tắc Thực thi Kỹ thuật (Fail-Closed & Multi-Role)

1. **Fail-closed mặc định:** Mọi endpoint ngoài danh sách public (`POST /auth/login`, `POST /auth/refresh`, health, OpenAPI dev) bắt buộc có `Bearer` JWT hợp lệ khớp `auth_session` còn hiệu lực (`revoked_at IS NULL AND expires_at > now`) và `tokenVersion == app_user.auth_version`.
2. **Helper chuẩn hóa role trong `CurrentUser`:**
   - Sử dụng `CurrentUser.isStudent()`, `isClassRepresentative()`, `isCvht()`, `isEventOwner()`, `isSystemAdmin()` — tự động chuẩn hóa tiền tố `ROLE_` và kiểm tra `roles != null`.
   - Tuyệt đối không kiểm tra phủ định (`!roles.contains("STUDENT")`) để cấp quyền nhạy cảm (như lộ tọa độ GPS hoặc dữ liệu lớp).
3. **Tách biệt ngữ cảnh FE (`401` vs `403`):**
   - `401 Unauthorized` (kèm `SESSION_EXPIRED` / hết phiên sau khi refresh cookie thất bại) → điều hướng về `/login`.
   - `403 Forbidden` (có JWT hợp lệ nhưng thiếu vai trò phù hợp route/tài nguyên) → điều hướng về trang `/unauthorized` với thông báo rõ ràng và nút quay về không gian phù hợp vai trò.
4. **Tính mở rộng Sprint 2+:**
   - Khi A1/A4 triển khai module phân công lớp (`QE-73`, `QE-60`), mọi kiểm tra dữ liệu lớp cho `CVHT` phải đối chiếu `classId` hoặc bảng phân công phía server (`R9`), không tin tham số truyền từ client.
