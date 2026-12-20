# Bằng chứng Kiểm thử Phủ định RBAC 5 Vai trò & Phạm vi Dữ liệu — `QE-51` / Subsumed `QE-50`

Thư mục này lưu toàn bộ nhật ký thực thi thật và ảnh chụp màn hình phục vụ kiểm toán **`[QA-RBAC/Subsumed QE-50]`** thuộc User Story **`QE-51`** (`NFR-QUAL-009`, `NFR-SEC-015`) trên nhánh Backend `test/QE-51-e2e-integration-and-rbac-negative` (nền `ac7f97bfc107a7ccc55acb5619eef8256f3d43dc`), đối chiếu Frontend read-only (`8a07a8551da2442fb963fece6cd8257dd487c67e`).

Báo cáo tổng hợp chính thức: [`docs/test/sprint3-rbac-negative-test-report.md`](../../test/sprint3-rbac-negative-test-report.md).

---

## 1. Danh mục tệp nhật ký kiểm thử (UTF-8 không BOM)

| Tệp | Nội dung | Kết quả |
|---|---|---|
| [`01_role_matrix_unit_test.txt`](01_role_matrix_unit_test.txt) | Bộ Unit Test bảo mật: `SessionJwtValidatorTest` (`4`), `SecurityConfigurationTest` (`110`), `RoleMatrixTest` (`476` = `79 × 6 + 2`), `SensitiveDataExposureTest` (`4`) | **`594/594 PASS`** (`17.877 s`) |
| [`02_rbac_data_scope_negative_it.txt`](02_rbac_data_scope_negative_it.txt) | Lần chạy đầu bộ `20` lớp Integration Test bảo mật/phạm vi dữ liệu trên PostgreSQL `17.11` | `232/233` (`1` lỗi fixture tại `RbacFiveRoleNegativeIT.rbacNeg03:583`, đã sửa & chạy lại ở `02b`) |
| [`02b_rbac_five_role_negative_it_rerun.txt`](02b_rbac_five_role_negative_it_rerun.txt) | Chạy lại `RbacFiveRoleNegativeIT` sau khi bổ sung đủ 2 nhánh kiểm tra `403 NOT_REGISTERED` (chưa đăng ký) và `404 NOT_FOUND` (đã đăng ký dùng `attendanceId` của SV khác) | **`10/10 PASS`** (`54.812 s`) |
| [`03_full_backend_verify_integration.txt`](03_full_backend_verify_integration.txt) | Bản lọc giữ nguyên vẹn các dòng Maven/kết quả từ `.\mvnw.cmd -B -ntp verify -Pintegration` với cấu hình Hikari CI (`.github/workflows/ci.yml`: `DB_POOL_SIZE=12`, `MINIMUM_IDLE=1`, `IDLE_TIMEOUT=10000`) trên PostgreSQL `17.11` sạch (`6.094` dòng gốc trong `target/qe51-full-verify.log`) | **`1.201/1.201` Unit + `609/609` IT = `1.810/1.810 PASS`** (`11:49 min`, `0` Selenium) |
| [`04_selenium_5role_rbac_negative.txt`](04_selenium_5role_rbac_negative.txt) | Selenium Full-Stack E2E (`Chrome 159.0.8154.108` ↔ FE read-only `:5173` ↔ BE dev `:8080` ↔ PG `17.11`): `AuthHardeningAndRbacSeleniumTest` (`3`) + `RbacFiveRoleNegativeSeleniumTest` (`4`) | **`7/7 PASS`** (`01:47 min`) |
| [`05_live_api_negative_probe_log.txt`](05_live_api_negative_probe_log.txt) | Probe HTTP sống trên `:8080` (ẩn danh, thu hồi phiên, 5 vai trò trên API Sprint 3, xác thực thực nghiệm `OBS-RBAC-01` & `OBS-RBAC-02`) + kiểm chứng `curl.exe -sS -i` body JSON `ApiError` của `401`/`403` | Đã chạy thật, dọn sạch fixture tạm (`audit_logs` bất biến) |

---

## 2. Danh mục ảnh chụp màn hình Selenium (`screenshots/`, `14` PNG)

| Tệp ảnh | Kịch bản kiểm chứng |
|---|---|
| [`screenshots/RBAC-UI-01_Anonymous_RedirectLogin.png`](screenshots/RBAC-UI-01_Anonymous_RedirectLogin.png) | `RBAC-UI-01`: Khách chưa đăng nhập truy cập 14 route bảo vệ đều bị chuyển hướng `/login` |
| [`screenshots/RBAC-UI-02_STUDENT_Unauthorized.png`](screenshots/RBAC-UI-02_STUDENT_Unauthorized.png) | `RBAC-UI-02`: `STUDENT` (`sv001`) truy cập trái route nhận trang `403` `/unauthorized` |
| [`screenshots/RBAC-UI-02_BCS_Unauthorized.png`](screenshots/RBAC-UI-02_BCS_Unauthorized.png) | `RBAC-UI-02`: Pure `CLASS_REPRESENTATIVE` truy cập trái route nhận `/unauthorized` |
| [`screenshots/RBAC-UI-02_CVHT_Unauthorized.png`](screenshots/RBAC-UI-02_CVHT_Unauthorized.png) | `RBAC-UI-02`: `CVHT` (`cvht01`) truy cập trái route nhận `/unauthorized` |
| [`screenshots/RBAC-UI-02_EVENT_OWNER_Unauthorized.png`](screenshots/RBAC-UI-02_EVENT_OWNER_Unauthorized.png) | `RBAC-UI-02`: `EVENT_OWNER` (`owner01`) truy cập trái route nhận `/unauthorized` |
| [`screenshots/RBAC-UI-02_SYSTEM_ADMIN_Unauthorized.png`](screenshots/RBAC-UI-02_SYSTEM_ADMIN_Unauthorized.png) | `RBAC-UI-02`: `SYSTEM_ADMIN` (`admin01`) truy cập trái route nhận `/unauthorized` |
| [`screenshots/RBAC-UI-03_Sidebar_STUDENT.png`](screenshots/RBAC-UI-03_Sidebar_STUDENT.png) | `RBAC-UI-03`: Sidebar cô lập của `STUDENT` (chỉ `/events`, `/calendar`, `/history`) |
| [`screenshots/RBAC-UI-03_Sidebar_BCS.png`](screenshots/RBAC-UI-03_Sidebar_BCS.png) | `RBAC-UI-03`: Sidebar cô lập của dual-role `STUDENT + CLASS_REPRESENTATIVE` (thêm `/review`) |
| [`screenshots/RBAC-UI-03_Sidebar_CVHT.png`](screenshots/RBAC-UI-03_Sidebar_CVHT.png) | `RBAC-UI-03`: Sidebar cô lập của `CVHT` (`/events`, `/calendar`, `/advisor/appeals`) |
| [`screenshots/RBAC-UI-03_Sidebar_EVENT_OWNER.png`](screenshots/RBAC-UI-03_Sidebar_EVENT_OWNER.png) | `RBAC-UI-03`: Sidebar cô lập của `EVENT_OWNER` (`/events`, `/events/new`, `/calendar`, `/owner/appeals`, `/owner/restrictions`) |
| [`screenshots/RBAC-UI-03_Sidebar_SYSTEM_ADMIN.png`](screenshots/RBAC-UI-03_Sidebar_SYSTEM_ADMIN.png) | `RBAC-UI-03`: Sidebar cô lập của `SYSTEM_ADMIN` (`/admin/users`, `/admin/assignments`, `/admin/imports`, `/admin/audit-logs`, `/admin/exports`) |
| [`screenshots/RBAC-UI-04_CrossClassStudent_404.png`](screenshots/RBAC-UI-04_CrossClassStudent_404.png) | `RBAC-UI-04`: `sv003` (`K49CNTT2`) mở trực tiếp URL sự kiện `K49CNTT1` → lỗi không có quyền/không tìm thấy, ẩn nút đăng ký & tiêu đề |
| [`screenshots/RBAC-UI-04_CrossOwner_404.png`](screenshots/RBAC-UI-04_CrossOwner_404.png) | `RBAC-UI-04`: `owner02` mở trực tiếp URL sự kiện của `owner01` → lỗi không có quyền/không tìm thấy, ẩn nút `Chỉnh sửa`/`QR` |
| [`screenshots/RBAC-UI-04_MustChangePassword_Guard.png`](screenshots/RBAC-UI-04_MustChangePassword_Guard.png) | `RBAC-UI-04`: Tài khoản `must_change_password = true` bị FE `RequireRole` ép giữ tại `/change-password` |

---

## 3. Lệnh tái lập

```powershell
# 1. Unit Security & RoleMatrix (không cần DB)
.\mvnw.cmd -B -ntp test -Dtest="RoleMatrixTest,SecurityConfigurationTest,SensitiveDataExposureTest,SessionJwtValidatorTest"

# 2. Full verify -Pintegration trên PostgreSQL 17 sạch (cấu hình Hikari giống CI QE-84)
docker compose down -v; docker compose up -d
$env:DB_POOL_SIZE="12"; $env:SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE="1"; $env:SPRING_DATASOURCE_HIKARI_IDLE_TIMEOUT="10000"
.\mvnw.cmd -B -ntp verify -Pintegration

# 3. Selenium 5-Role RBAC Negative UI (khi BE :8080 và FE :5173 đang chạy)
.\mvnw.cmd -B -ntp test -Pselenium-test "-Dtest=AuthHardeningAndRbacSeleniumTest,RbacFiveRoleNegativeSeleniumTest" "-Drbac.evidence.dir=docs/Test_Evidence/RBAC_QE50/screenshots"
```

---

## 4. Rà soát an toàn (`R7`)

- `0` JWT thô (`eyJhbGci...`) trong toàn bộ tệp bằng chứng (`17` chuỗi Bearer JWT trong dump lỗi MockMvc ở `02_rbac_data_scope_negative_it.txt` và token trong probe HTTP ở `05_live_api_negative_probe_log.txt` đều đã được che bằng `<REDACTED_JWT>`).
- `0` secret thật, `0` mật khẩu thật ngoài tài khoản demo chuẩn (`Demo@12345`), `0` dữ liệu PII sinh viên thật.
- Mọi tệp `.txt` đều ở chuẩn **UTF-8 không BOM** (`0` byte NULL UTF-16LE).
