# Tài liệu Nghi thức Scrum Sprint 1 & Definition of Done (DoD) — QNU-Events

> **Jira Task:** `QE-81` · **Dự án:** QNU-Events (Nhóm 1 — Đại học Quy Nhơn)  
> **Ngày cập nhật:** 28/11/2026  
> **Nguyên tắc R1 (`AGENTS.md`):** Tài liệu này chỉ tổng hợp các sự kiện, số liệu và quyết định có bằng chứng thật từ lịch sử Git, Jira (`QE`, Board 4), CI/CD, báo cáo kiểm thử và Báo cáo Sprint 1. **Tuyệt đối không bịa ngày họp, biên bản hay lời thoại cuộc họp.** Các trường thông tin cuộc họp trực tiếp/online chưa lưu biên bản được giữ nguyên trạng thái chờ thành viên xác nhận bổ sung.

---

## 1. Definition of Done (DoD) Chính thức — QNU-Events

Một **User Story / Task / Bug** chỉ được chuyển sang trạng thái **`Done`** trên Jira khi đáp ứng đồng thời **toàn bộ** tiêu chí sau:

1. **Hoàn thiện chức năng & Acceptance Criteria (AC):** Đáp ứng toàn bộ AC trên ticket Jira, không còn chức năng chạy nửa vời; mọi ràng buộc nghiệp vụ (thời gian, quyền hạn, quota, điểm danh) được xác thực ở phía Backend (**R9**).
2. **Quy trình Git & Code Review:** Phát triển trên nhánh riêng gắn Jira key (`feature/QE-xx-*` hoặc `fix/QE-xx-*`, **R3**), commit theo Conventional Commits kèm `[QE-xx]` (**R4**), mở Pull Request vào `develop` và được review qua PR (không push thẳng vào `main`/`develop`).
3. **Kiểm chứng tự động (CI & Local — R2, R5):**
   - **Backend:** `.\mvnw.cmd -B -ntp verify -Pintegration` (Unit + Integration tests trên PostgreSQL 17) xanh 100%, không dùng `@Disabled` hay `-DskipTests`.
   - **Frontend:** `npm run lint` (`0` errors, `0` warnings), `npm run typecheck`, `npm run test -- --run`, `npm run build` đều PASS.
4. **Hợp đồng API & Schema:** Nếu có thay đổi DTO/endpoint, đã đồng bộ `docs/api/sprint1-contract.md` trên cả BE & FE; không tự ý sửa migration đã merge (**R6**).
5. **Bằng chứng & Tài liệu:** Quyết định kỹ thuật ngoài SRS đã ghi vào `docs/decisions.md` dạng `ASSUMPTION` (**R11**); ticket Jira có comment đính kèm link PR/commit/tài liệu nghiệm thu (**R10**).
6. **Xử lý Bug:** Mọi lỗi QA phát hiện được log thành issue loại `Bug` trên Jira, gắn với GitHub Issue tương ứng và có kiểm thử hồi quy xác nhận trước khi đóng.

---

## 2. Dòng thời gian thực tế Sprint 1 (`Sprint 41` — đối chiếu Jira & Git)

| Mốc thời gian | Sự kiện thực tế (có log đối chiếu) | Nguồn bằng chứng |
|---|---|---|
| `05/11/2026` | Khởi tạo Sprint 1 (`Sprint 41`) trên Jira Board 4 | Jira API (`createdDate: 2026-11-05T16:20:27Z`) |
| `09/11/2026` | Chạy kế hoạch giải cứu Sprint 1 (`sprint1-rescue-plan.md`), hoàn thành & nghiệm thu 10 hạng mục MVP lõi (`QE-28, 56, 57, 61, 64, 65, 66, 70, 71, 72`) | `docs/scrum/jira-change-log.md` |
| `17/11/2026` | Lập kế hoạch trước Sprint 2 (`Sprint 42`) & Sprint 3 (`Sprint 43`); tạo 5 ticket Epic 7 (`QE-81..QE-85`); đóng và mở lại Sprint 1 gia hạn đến `20/11/2026` (bổ sung 17 hạng mục thiết kế, kiểm thử, tài liệu & hoàn thiện lên tổng `27` items / `100` SP) | `docs/scrum/jira-change-log.md` |
| `18–23/11/2026` | Triển khai & merge các PR thiết kế kiến trúc (`QE-6, 8, 36`), hoàn thiện nghiệp vụ (`QE-15, 20, 31, 37, 38, 41, 44, 45, 54`), kiểm thử tổng thể (`QE-29, 82, 83`: `155` manual black-box / `259` total TCs, `359` `.bru`, `35` Selenium tests, `4` JMeter plans), và phát hiện 15 bug duy nhất trên GitHub Issues | GitHub PR `#1–#48` (BE), `#1–#4` (FE), `docs/Test_Evidence/TEST_REPORT.md` |
| `24/11/2026` | Rà soát tổng thể Tech Lead & Scrum Master: bổ sung mục tiêu Sprint 41, tạo 15 Jira Bugs (`QE-86`–`QE-100`), bổ sung bằng chứng vào 11 ticket thiếu comment, vá các lỗi BE/FE trên nhánh `fix/QE-70-*`, chuẩn hóa tài liệu Sprint 1 | `docs/scrum/jira-change-log.md`, `docs/test/sprint1-test-execution-report.md` §5 |
| `25–26/11/2026` | Merge toàn bộ PR hoàn thiện & vá lỗi (`BE PR #49–#52`, `FE PR #14–#19`) vào `develop` và phát hành lên `main`; đóng **15/15 Jira Bugs (`QE-86`–`QE-100`)** sang `Done`; hoàn tất **41/41 hạng mục Sprint 1 (`Sprint 41`)**; kiểm đếm trên `main` đạt `151` BE `@Test` & `45` FE Vitest | GitHub `origin/main` (`eaff6f1` BE, `5f7bb00` FE), Jira Board 4 |
| `28/11/2026` | Chuẩn hóa & đồng bộ toàn diện hồ sơ tài liệu trước Tuần 9 & Sprint 2 (`D-1` → `D-10`, `Proposal v2` 5 vai trò, `SRS v1.1`, `v2-schema-blueprint.md`, `error-codes.md`, `AGENTS.md` / `CODEOWNERS`) | Nhánh `docs/QE-81-pre-sprint2-docs-alignment` (BE) & `docs/QE-70-sync-sprint1-contract` (FE) |

---

## 3. Tổng hợp Sprint 1 Review (Dữ liệu thật)

- **Ngày họp Review nhóm:** `[Chờ thành viên xác nhận ngày/giờ họp thực tế]`
- **Thành phần tham dự:** `[Chờ thành viên xác nhận điểm danh thực tế: Trần Thanh Cường, Nguyễn Huy Hoàng, Khánh Dương Nguyễn, Huỳnh Hữu Đan, Nguyễn Nhật Khánh]`
- **Phạm vi hoàn thành trên Jira (`Sprint 41`, kiểm chứng `28/11/2026`):** **41/41 hạng mục `Done`** (gồm **27** Story/Task `100 SP` ban đầu + **14** Bug `QE-86..100`, cộng `QE-95` trong 15 Bugs):
  - Trần Thanh Cường (A0): 27 SP (`QE-6, 8, 36, 64, 70`)
  - Khánh Dương Nguyễn (A2): 20 SP (`QE-28, 29, 45, 71, 81, 82`)
  - Huỳnh Hữu Đan (A3): 19 SP (`QE-20, 44, 54, 56, 57`)
  - Nguyễn Nhật Khánh (A4): 19 SP (`QE-25, 31, 41, 61, 72, 83`)
  - Nguyễn Huy Hoàng (A1): 15 SP (`QE-15, 37, 38, 65, 66`)
- **Kết quả kiểm thử xác minh (`main` `26/11/2026` & `28/11/2026`):**
  - BE: **151 `@Test`** (**40/40** Unit Tests PASS cục bộ không cần PostgreSQL + **111** Integration Tests chạy trên PostgreSQL 17 qua CI).
  - FE: **45/45** Vitest PASS (12 files), `oxlint` 0 lỗi/0 cảnh báo, `tsc` & `vite build` PASS; **7/7** Playwright E2E (mocked API).
  - QA Suites: **155** mã TC hộp đen duy nhất (**259** tổng ca), **359** `.bru` API files, **35** Selenium `@Test`, **4** JMeter performance plans.
- **Defect & Remediation:** Toàn bộ **15/15** Jira Bugs (`QE-86`–`QE-100`) đã hoàn tất fix và chuyển sang **`Done`** qua `BE PR #49–#52` & `FE PR #14–#19`.

---

## 4. Sprint 1 Retrospective (Tổng hợp vấn đề thật & Hành động cải tiến cho Sprint 2)

- **Ngày họp Retrospective:** `[Chờ thành viên xác nhận ngày/giờ họp thực tế]`
- **Điểm làm tốt:**
  1. Hoàn thiện toàn bộ luồng cốt lõi MVP Sprint 1 (Auth/Session/RBAC, Event CRUD/Preview/Publish, Atomic Registration, Dynamic QR + 3-attempt limit, Student History & Immutable Audit Logs).
  2. Hệ thống kiểm thử đa tầng (JUnit Unit/IT, Vitest, Bruno API, Selenium UI, JMeter) phát hiện kịp thời nhiều lỗi biên, lệch múi giờ, race condition và pool starvation trước khi sang Sprint 2.
  3. Giao diện Frontend đã đồng bộ Design Tokens và Layout Shell với Figma (`#F3F8FC`, `#0789B7`, `#25435E`).
- **Điểm tồn tại (bằng chứng thực tế):**
  1. **Quản trị nhánh & commit:** `origin/main` tụt lại sau `origin/develop` (thiếu release PR cuối Sprint 1), chưa bật Branch Protection; 28/100 commit trên BE chưa tuân thủ đầy đủ Conventional Commits + `[QE-xx]` (**R4**).
  2. **Quản lý Bug bị phân tán:** QA log 17 GitHub Issues (gồm 3 issue trùng của `BUG-13`) nhưng chưa đồng bộ sang Jira (`0` Jira Bug trước ngày 24/11).
  3. **Hợp đồng BE ↔ FE và quản lý Migration:** Phát sinh lệch DTO (`Page<HistoryItem>`, `alreadyRegistered` vs `cached`, `facultyName` vs `faculty`) và 3 PR Sprint 2 (`#10/#11/#12`) cùng tự tạo `V2__event_pools.sql` vi phạm R6.
- **Hành động cam kết cho Sprint 2:**
  1. Bật Branch Protection trên `main` và `develop` (bắt buộc PR + CI xanh).
  2. Mọi Bug phát hiện phải log trực tiếp trên Jira (type `Bug`, kiểm tra trùng trước khi tạo) và liên kết PR fix.
  3. A0 tổng hợp & đóng băng migration `V2__...` duy nhất trên `develop` trước khi rebase các nhánh tính năng Sprint 2 (`QE-12, 39, 40, 36, 73`).
  4. Cài đặt kiểm tra commit message / cập nhật ngay `docs/api/sprint1-contract.md` (và `sprint2-contract.md`) khi có bất kỳ thay đổi DTO nào.

---

## 5. Lịch trình Sprint 2 & Sprint 3 (Khớp Jira Board 4 — Cập nhật 30/11/2026)

| Sprint | Jira Sprint ID | Thời gian | Trạng thái Jira (`30/11`) | Khối lượng | Mục tiêu chính |
|---|---|---|---|---|---|
| **Sprint 1** | `41` | `05/11/2026` → `20/11/2026` | `closed` (**`42/42 Done`** gồm `QE-95` · `100 SP`) | `19 Task + 8 Story + 15 Bug` | Hoàn thành MVP Sprint 1 (`40 unit + 111 IT = 151 BE`, `45 FE Vitest`) |
| **Sprint 2** | `42` | `23/11/2026` → `06/12/2026` | `active` (**20 Stories · 89 SP · 59 Subtasks · 0 NonStory**) | `A0: 13 · A1: 16 · A2: 21 · A3: 20 · A4: 19 SP` | Hạ tầng nền `V2` + `Outbox → Notifications` + `EvidenceStoragePort` + vá P0 (`QE-101`), Auth hardening (`QE-30`), Sự kiện/Pools/State/Phân công (`QE-12, 32, 102, 103`), Đăng ký/Waitlist/Hủy + Import (`QE-39, 40, 104, 62, 85`), GPS/Evidence/Proxy/BCS (`QE-55, 42, 19, 43`), History/Appeal/Proxy file/Security (`QE-58, 59, 60, 24, 49`) |
| **Sprint 3** | `43` | `07/12/2026` → `20/12/2026` | `future` (**18 Stories · 78 SP · 46 Subtasks · 0 NonStory**) | `A0: 10 · A1: 14 · A2: 18 · A3: 20 · A4: 16 SP` | Offline & Sync (`QE-33, 76, 77, 78`), Chế tài No-show (`QE-14`), Google OAuth2 & Staging/CI-CD (`QE-74, 84`), Quản trị TK & Cấp TK SV & Lịch & Live (`QE-35, 73, 75, 105`), Export/Audit/Retention/Backup/JMeter/E2E/OWASP (`QE-63, 23, 47, 48, 46, 51, 10`) |
| **Backlog ngoài Sprint** | — | — | `7 Epics` (`0` Task lẻ) | `QE-1..5, QE-79..80` | Đã Archive các Task/umbrella thừa (`QE-7, 9, 11, 13, 16, 17, 18, 21, 22, 26, 27, 34, 50, 52, 53`); `15/15` Bugs Sprint 1 đã `Done` trong Sprint 41 |
