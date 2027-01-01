# Hướng dẫn & Quy tắc dành cho AI-Agent — QNU-Events

> Tài liệu này là nguồn sự thật (Single Source of Truth) ràng buộc mọi AI-Agent khi tham gia phát triển dự án QNU-Events (Sprint 1 → Sprint 4 và các đợt bảo trì tiếp theo).  
> Kế hoạch Sprint 1: [`docs/agent/sprint1-rescue-plan.md`](docs/agent/sprint1-rescue-plan.md) · Lược đồ `V2` đóng băng: [`docs/Design/v2-schema-blueprint.md`](docs/Design/v2-schema-blueprint.md) · Nhật ký quyết định: [`docs/decisions.md`](docs/decisions.md) · Thiết kế & Kế hoạch Sprint 4: [`docs/superpowers/specs/2027-01-01-sprint4-release-hardening-design.md`](docs/superpowers/specs/2027-01-01-sprint4-release-hardening-design.md) / [`docs/superpowers/plans/2027-01-01-sprint4-release-hardening.md`](docs/superpowers/plans/2027-01-01-sprint4-release-hardening.md).

---

## 1. Bộ 12 Quy tắc Bắt buộc (Rules of Engagement)

| # | Quy tắc | Chi tiết |
|---|---|---|
| **R1** | **Không bịa số liệu / bằng chứng** | Tuyệt đối không tạo biên bản họp, kết quả test, bug, commit hay PR giả. Mọi số liệu báo cáo, khai bảng điểm phải lấy từ dữ liệu chạy thật trên git, Jira và kết quả test tự động. |
| **R2** | **Không làm yếu test** | Cấm dùng `@Disabled`, cấm xóa assertion, hạ thấp ngưỡng kiểm thử hoặc thêm `-DskipTests` để "xanh" build. Nếu test fail 3 lần liên tiếp, ghi rõ vào `BLOCKERS.md`, dừng lại và xin ý kiến con người. |
| **R3** | **Một nhánh = Một Jira key** | Đặt tên nhánh theo cú pháp: `feature/QE-xx-<ten-ngan-gon>`, `fix/QE-xx-<ten>`, `perf/QE-xx-<ten>`, `docs/QE-xx-<ten>` hoặc `chore/QE-xx-<ten>`. Không bao giờ push trực tiếp vào `main` hay `develop`; mọi thay đổi phải qua Pull Request. |
| **R4** | **Quy ước Commit (Conventional Commits)** | Cú pháp: `type(scope): mô tả ngắn [QE-xx]` với `type` ∈ {`feat`, `fix`, `perf`, `test`, `docs`, `chore`, `refactor`, `ci`}. Mỗi commit giải quyết một mục đích rõ ràng. |
| **R5** | **Kiểm chứng trước khi commit** | Chạy lệnh kiểm tra bắt buộc trước mỗi commit: <br>• BE: `bash ./mvnw -B -ntp verify` (hoặc `.\mvnw.cmd -B -ntp verify`; thêm `-Pintegration` khi có PostgreSQL 17)<br>• FE: `npm run lint && npm run typecheck && npm run test -- --run && npm run build` |
| **R6** | **Không sửa migration đã merge** | Schema Flyway (`V1__sprint1_core_schema.sql`, `V2__sprint2_core_extensions.sql`) một khi đã merge vào `develop` là bất biến. Mọi thay đổi cấu trúc DB (nếu được phê duyệt) phải tạo file mới `V3__...` bởi Agent nền tảng (`A0`). Sprint 4 khóa cứng **0 `V3` migration**. |
| **R7** | **Không commit bí mật** | Tất cả secrets (`JWT_SECRET`, `QR_SIGNING_SECRET`, `DB_PASSWORD`, `SPRING_MAIL_PASSWORD`, Google secret) phải đọc qua biến môi trường. File `.env.example` / `.env.staging.example` chỉ chứa giá trị mẫu/placeholder. Tuyệt đối không in mật khẩu, JWT, URL kích hoạt/đặt lại mật khẩu hay token QR đầy đủ ra log. |
| **R8** | **Tuân thủ phạm vi phân công** | Mỗi agent chỉ được sửa các file nằm trong phạm vi của mình (xem Bảng phạm vi bên dưới). Nếu cần sửa đổi thành phần dùng chung hoặc của module khác, phải mở thảo luận trong PR, không tự ý sửa. |
| **R9** | **Server là nguồn sự thật** | Nghiệp vụ về thời gian, quyền hạn, quota giữ chỗ phải do backend xác thực. Tuyệt đối không tin tưởng dữ liệu gửi lên từ client (role, studentId, classId, client timestamp). |
| **R10** | **Quản trị Jira (TWG)** | Luôn chạy `help describe` trước khi gọi lệnh → đọc trạng thái hiện tại → cập nhật theo lô nhỏ (≤ 10 item) → đọc lại xác minh → ghi nhật ký vào `docs/scrum/jira-change-log.md`. Không dùng lệnh xóa hoặc cờ hủy diệt. |
| **R11** | **Quản lý giả định** | Mọi quyết định kỹ thuật chưa có trong SRS phải được ghi vào `docs/decisions.md` dưới dạng **Assumption (chưa duyệt)**, không tự ý coi là đã chốt. |
| **R12** | **Dừng và hỏi khi thiếu thông tin** | Khi gặp điểm chặn (thiếu quyền, thiếu link thiết kế, thiếu remote), phải dừng lại và yêu cầu con người hỗ trợ, không tự ý đoán hay đi đường vòng qua cơ chế bảo mật. |

---

## 2. Bảng Phân công & Phạm vi Thư mục / File (Scope Table — Cập nhật Sprint 2–4)

| Agent | Thành viên (Owner) | Nhiệm vụ chính (Sprint 1 → Sprint 4) | Phạm vi file được phép sửa đổi |
|---|---|---|---|
| **A0** | **Trần Thanh Cường** (`@GMIOS25`) | Duy nhất tạo migration `V2__sprint2_core_extensions.sql` (`R6`), `V2` + `Outbox` + `Notifications` + `EvidenceStoragePort` + P0 (`QE-101`), `Auth` hardening & Google OAuth (`QE-30`, `QE-74`), CI/CD & OpenAPI (`QE-84`), Sprint 4 Release Hardening (`QE-223`–`QE-228`: 2-store backup/VPS Config-as-Code, `G6`, `SmtpEmailSender`, drift fixes, FE Docker/CI hardening & live VPS deploy) | `config/`, `auth/` (`QE-30`, `QE-74`), `common/`, `mail/`, `outbox/`, `notification/`, `evidence/EvidenceStoragePort*` & `LocalPrivateFsEvidenceStorage*`, `db/migration/`, `deploy/`, `scripts/ops/`, root FE scaffold & `src/features/auth/`, `.github/`, `docs/agent/` |
| **A1** | **Nguyễn Huy Hoàng** (`@hoangkq157`) | Quản lý Sự kiện (`QE-65`, `QE-66`, `QE-12`, `QE-32`, `QE-102` / `UC005–UC007`, `QE-75`, `QE-105`), quản trị tài khoản, phân công BCS/CVHT & cấp TK SV (`QE-35`, `QE-73`, `QE-103` phối hợp A0), phối hợp A2 (`QE-39`, `QE-40`) | `event/`, `admin/` (user/role & class assignments), phối hợp `auth/` & `registration/`, `FE src/features/events/` & `admin/` |
| **A2** | **Khánh Dương Nguyễn** (`@YangKlee`) | Giữ suất, Waiting List & Hủy (`QE-71`, `QE-39`, `QE-40`), Chế tài No-show (`QE-14`), CSV/Excel Import (`QE-104`, `QE-62` / `UC025–UC026`) & Export (`QE-63`), QA & Load/E2E (`QE-28`, `QE-85`, `QE-46`, `QE-51`) | `registration/`, `importer/`, `FE src/features/registration/` & FE import, `src/test/**/e2e/`, `docs/test/` |
| **A3** | **Huỳnh Hữu Đan** (`@Dan28-05`) | Dynamic QR & Điểm danh (`QE-56`, `QE-57`, `QE-54`), GPS (`QE-55`), Offline Sync (`QE-33`, `QE-76..78`), Upload/Proxy Evidence & BCS duyệt (`QE-19`, `QE-42`, `QE-43`) | `attendance/`, `evidence/` *(đồng sở hữu với A4; không sửa `EvidenceStoragePort*` của A0)*, `FE src/features/attendance/`, `FE src/features/evidence/` |
| **A4** | **Nguyễn Nhật Khánh** (`@KHANHSKY0808`) | Lịch sử (`QE-72`, `QE-58`), Audit log & tra cứu (`QE-61`, `QE-23` / `UC028`), Khiếu nại 2 vòng (`QE-59`, `QE-60`), Evidence visibility/retention (`QE-24`, `QE-47`), Backup & Security/Docs (`QE-48`, `QE-49`, `QE-10`, `QE-80`) | `audit/`, `student/` (history), `appeal/`, `evidence/` *(đồng sở hữu với A3; không sửa `EvidenceStoragePort*` của A0)*, `FE src/features/history/`, `FE src/features/appeal/`, `docs/` |

---

## 3. Hiện trạng Nền & Lệnh Build, Test, Kiểm tra (Cập nhật Sprint 4)

- **Baseline Backend (`develop`):** **Spring Boot `4.1.4`** · **Java 21** · **PostgreSQL 17** · Flyway `V1` + `V2` (21 bảng, 0 `V3`) · **23 `@RestController` / 81 REST endpoints** (`RoleMatrixTest` **`488`** tests) · Email adapter qua `APP_MAIL_PROVIDER` (mặc định `file`, hỗ trợ `smtp` với fail-fast config).
- **Số liệu kiểm thử xác minh gần nhất (`R1`):** **`1,252` unit tests + `631` integration tests** (`1,883` tests, `0` skipped, `0 @Disabled`) trên GitHub Actions BE CI runs `53123886806` / `53132612699`.
- **Tóm tắt Sprint 4 (`QE-223` → `QE-228`):** Đóng `G7/F7` (2-store backup + `BACKUP_OFFHOST_HOOK` + `deploy/vps/`), đóng `G6` (tối ưu khóa `RegistrationService` đạt JMeter Plan `02` `p95 = 709 ms`, `0%` lỗi, `0` overbooking), đóng `X02` (`SmtpEmailSender`, mặc định `file`), sửa drift BE↔FE (`GET /review/evidences/events`, Owner GPS `suspiciousFlag`, `GET /owner/restrictions`, picker admin, `EventEditIT`), hardening FE Docker non-root cổng `8080` + Trivy + `e2e:live`, và triển khai VPS live `https://qnuevents.cuog-hub.me`.

### Backend (Spring Boot 4.1.4 - Java 21 - PostgreSQL 17)
```powershell
# Chạy toàn bộ Unit test (không cần PostgreSQL)
.\mvnw.cmd -B -ntp test

# Kiểm tra compile và unit tests (Lưu ý: pom.xml chưa cấu hình plugin định dạng tự động)
.\mvnw.cmd -B -ntp verify

# Chạy toàn bộ Unit test + Integration test (cần PostgreSQL 17 đang chạy)
.\mvnw.cmd -B -ntp verify -Pintegration
```

### Frontend (React 19 + TypeScript 7 + Vite 8)
```powershell
# Cài đặt thư viện
npm ci

# Kiểm tra kiểu & lint
npm run lint
npm run typecheck

# Chạy unit test giao diện (Vitest)
npm run test -- --run

# Build production
npm run build

# Playwright E2E (mocked) & Live FE-BE Smoke E2E
npm run e2e
npm run e2e:live
```
