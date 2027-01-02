# QNU-Events — Các việc cần sửa và kiểm thử theo use case

> **Cập nhật Sprint 4 (`01/01/2027`):** Đã hoàn tất Release Hardening & Go-Live trên cặp phát hành **BE `main @ 21980d1`** (PR `#166`–`#172`) và **FE `main @ 9c20bbf`** (PR `#78`–`#80`; README `#81`) tại **`https://qnuevents.cuog-hub.me`**. Đóng sạch `G6` (`p95 = 709 ms`), `G7/F6/F7` (cron `*/10` 2-store + diễn tập VPS Lần 3), `G9` (`APP_RETENTION_ENABLED=true`), `X02` phần mã nguồn (`SmtpEmailSender`, mặc định `file`), drift BE↔FE (`QE-226`, gồm hậu kiểm GPS `suspiciousFlag`, BCS `0` lỗi `403`, picker không raw UUID), FE Docker non-root `:8080` + Trivy + `e2e:live` (`QE-227`) và `ufw` an toàn (`QE-228`). Các hạng mục còn phụ thuộc hạ tầng ngoài (Google Cloud Console origin `Q-AUTH-03`, credentials SMTP thật, kho off-host bên thứ 3 `A-BKP-05`, thử nghiệm điện thoại vật lý) được giữ nguyên trạng thái trung thực (`R1`).

## Việc còn lại ngoài mã nguồn (External / Physical Ops)

1. **Google Cloud Console & `Referrer-Policy` cho `https://qnuevents.cuog-hub.me` (`UC001` / `Q-AUTH-03`):** Đã xác nhận `https://qnuevents.cuog-hub.me` đã lưu trong **Authorized JavaScript origins** và `GOOGLE_CLIENT_ID` khớp cả `.env.staging` lẫn FE bundle. Phát hiện sáng `02/01/2027`: `Referrer-Policy: no-referrer` trên SPA chặn Google GIS iframe kiểm tra origin → đã đổi SPA sang `strict-origin-when-cross-origin` (giữ `no-referrer` ở `/api/*`), chờ deploy lại VPS và chạy lại `LIVE_READONLY=1 e2e:live`.
2. **Gửi email SMTP thật (`X02` — ĐÃ ĐÓNG LIVE `01/01/2027`):** Resend domain `qnuevents.cuog-hub.me` đã `Verified` (`ap-northeast-1`, 4 bản ghi DNS thêm trên Namecheap), đã nạp API key Sending-only vào `.env.staging` (`600 root:root`) và kích hoạt `APP_MAIL_PROVIDER=smtp` (`smtp.resend.com:587`, `TLSv1.3 Verify return code: 0`).
3. **Cấu hình kho sao lưu ngoài VPS (`A-BKP-05` / `UC029`):** Backup 2-store (`evidence` + `evidence-archive`) + cron `*/10` + diễn tập khôi phục Lần 3 (`4s` backup / `8s` restore) + `APP_RETENTION_ENABLED=true` đã chạy thật trên VPS. Khi có kho phụ độc lập (S3/R2/VPS phụ), gắn script đồng bộ vào `BACKUP_OFFHOST_HOOK`.
4. **Kiểm thử hiện trường trên điện thoại thật qua HTTPS (`UC015`, `UC016`, `UC017`, `UC019`):** Thử camera QR động, GPS ngoài trời, tải ảnh và đồng bộ offline trên thiết bị di động thật.

## UC001–UC029

| ID | Chức năng | Trạng thái | Cần sửa hoặc cấu hình gì | Điều kiện chốt |
| --- | --- | --- | --- | --- |
| UC001 | Đăng nhập nội bộ và qua Google QNU | **PARTIAL (chờ deploy fix `Referrer-Policy` SPA)** | Đã xác nhận `https://qnuevents.cuog-hub.me` đã lưu trên Google Cloud Console & khớp `GOOGLE_CLIENT_ID` ở VPS `.env.staging` + FE bundle (`01–02/01/2027`). Đã sửa `Referrer-Policy` SPA `no-referrer` → `strict-origin-when-cross-origin` (giữ `no-referrer` ở `/api/*`) để Google GIS đọc được origin (`Q-AUTH-03`). | Deploy bản sửa lên VPS, xác nhận `LIVE_READONLY=1 e2e:live` `1 passed` (`0` lỗi console) và thử đăng nhập email QNU vs Gmail cá nhân. |
| UC002 | Quản trị tài khoản, phân quyền và phân công lớp | **PASS** | `QE-226` (`FE #79`) đã thay ô dán raw UUID ở `ClassAssignmentForm` bằng bộ chọn người dùng tìm qua `GET /api/v1/admin/users?q=`. Phần gửi thư thật theo dõi ở X02. | Đã qua Vitest, mocked E2E và full-mode `e2e:live` (`5/5 PASS`). |
| UC003 | Đăng xuất và kết thúc phiên | **PASS** | Giữ triển khai hiện có. | Đăng xuất thiết bị hiện tại và đăng xuất tất cả. Các phiên đã thu hồi không gọi được API bảo vệ. |
| UC004 | Tạo, xem trước và công bố sự kiện | **PASS** | Giữ triển khai hiện có. | Owner tạo nháp, preview và publish. Chặn trường hợp chưa preview hoặc version cũ. |
| UC005 | Sửa sự kiện | **PASS** | `QE-226` (`BE #167`) đã bổ sung regression test `EventEditIT` cho `PUBLISHED_LOCKED` (giữ nguyên `PublishedEditPolicy` & FE `publishedEdit.ts`). | Owner sửa được trường cho phép; thay đổi trường đã khóa bị từ chối. |
| UC006 | Xóa sự kiện nháp | **PASS** | Giữ triển khai hiện có. | Xóa đúng nháp đủ điều kiện. Sự kiện đã công bố đi theo luồng hủy. |
| UC007 | Lịch sự kiện tuần và tháng | **PASS** | Giữ triển khai hiện có. | SV, CVHT và Owner thấy lịch đúng phạm vi và múi giờ. |
| UC008 | Quản lý vòng đời sự kiện và theo dõi người tham gia | **PASS** | `QE-226` (`BE #167`, `FE #79`) đã expose GPS `suspiciousFlag` (+ `suspiciousReason`, `checkinDistanceMeters`, `gpsAccuracyMeters`) **chỉ cho `EVENT_OWNER`** kèm badge *"Vị trí cần kiểm tra"* trên `EventParticipantsMonitor` & `EventParticipantsPage` (đóng đề xuất hậu kiểm GPS). | Đã kiểm chứng `EventParticipantsIT` (0 rò sang DTO sinh viên) và Vitest/live smoke. |
| UC009 | Tìm và xem chi tiết sự kiện | **PASS** | Giữ triển khai hiện có. | Tìm kiếm, lọc, phân trang, dữ liệu rỗng và giới hạn sự kiện theo đối tượng. |
| UC010 | Đăng ký giữ suất và phân pool | **PASS (Đóng `G6`, `01/01/2027`)** | `QE-224` (`BE #170`, `fc45b3c`) đã tối ưu vùng găng `events FOR UPDATE` cho cả nhánh có pool và không pool bằng PostgreSQL writable CTE nguyên tử. | Đo lại JMeter Plan `02` nguyên bản (`50 VU / 10 slots / pool ALL`): **`p95 = 709 ms`** (`<= 2.000 ms`, nhanh hơn `2,82×`), `p99 = 721 ms`, `Tech% = 0%`, `0` overbooking (`pool.used = 10`, `wl = 40`). |
| UC011 | Hủy đăng ký và tự đôn danh sách chờ | **PASS** | Giữ triển khai hiện có. | Kiểm mốc hủy 12 giờ theo trạng thái, trả suất và đôn đúng thứ tự. |
| UC012 | Tra cứu trạng thái và vị trí chờ | **PASS** | Giữ triển khai hiện có. | Vị trí cập nhật đúng sau khi có người hủy hoặc được đôn. UI phân biệt chờ với suất đã xác nhận. |
| UC013 | Cấu hình đối tượng, quota và phương thức điểm danh | **PASS** | Giữ triển khai hiện có. | Validate pool, đối tượng và cửa sổ điểm danh ở cả form và backend. |
| UC014 | Chế tài no-show và gỡ chế tài | **PASS** | `QE-226` (`BE #167`, `FE #79`) đã bổ sung `GET /api/v1/owner/restrictions` + danh sách tìm kiếm/lọc & nút *"Gỡ chế tài"* 1-click ở `OwnerRestrictionLiftPage` (bỏ nhập raw UUID). | Đã kiểm chứng `OwnerRestrictionsIT`, `RoleMatrixTest` (`488/488`), Vitest và full-mode `e2e:live` (`5/5 PASS`). |
| UC015 | Điểm danh QR động | **PARTIAL** | Chưa có bằng chứng cần sửa code. Cần web HTTPS và camera điện thoại thật. | SV đã đăng ký quét mã còn hạn trong giờ điểm danh và thấy kết quả sau khi tải lại trang. Mã hết hạn sau cả thời gian ân hạn bị từ chối và không ghi điểm danh. Giữ bằng chứng hai ca. |
| UC016 | Điểm danh GPS | **PARTIAL** | Bổ sung thông báo phía trên nút lấy vị trí ở FE `src/features/attendance/index.tsx`. Nêu mục đích, ai có quyền xem và thời hạn lưu theo chính sách GPS đã xác nhận. Chưa có bằng chứng phải sửa logic tính khoảng cách. | Trên điện thoại qua HTTPS: trong bán kính được ghi nhận, ngoài bán kính bị từ chối, không cấp quyền/không lấy được vị trí thì báo lỗi. Nội dung thông báo phải xuất hiện trước khi lấy vị trí. |
| UC017 | Nộp ảnh minh chứng và nộp hộ | **PARTIAL** | Sửa thông báo lưu ảnh ở FE `src/features/evidence/ImageUploader.tsx` và `ProxyEvidenceUploader.tsx`. Nêu mốc 150 ngày áp dụng cho ảnh online, ngoại lệ khiếu nại và việc chuyển kho. Chưa có bằng chứng phải sửa API upload. | Qua HTTPS trên điện thoại: nộp cho mình và nộp hộ đúng người, kết quả `PENDING`. Ảnh không hợp lệ/nộp quá hạn bị từ chối. Mất mạng thì báo lỗi hoặc `Chờ đồng bộ` theo phạm vi hỗ trợ, chỉ báo `PENDING` sau khi server nhận ảnh. |
| UC018 | Giới hạn lượt thử và chống điểm danh trùng | **PASS** | Giữ triển khai hiện có. | Kiểm tra số lượt thử, trạng thái sau tải lại trang và không tạo điểm danh trùng khi gửi lại. |
| UC019 | Điểm danh ngoại tuyến và đồng bộ | **PARTIAL** | Đã có hàng đợi IndexedDB và kiểm thử. Ưu tiên kiểm thiết bị thật. Chốt phạm vi mở app khi đang offline theo SRS trước khi quyết định có cần bổ sung cơ chế tải app offline. | Test QR/GPS/ảnh theo luồng hỗ trợ. Mất mạng → lưu đúng tài khoản → có mạng lại → đồng bộ. Kiểm reload sau khi đã lưu, hết phiên, đổi tài khoản, retry/trùng và hết cửa sổ 24 giờ. |
| UC020 | Xem và duyệt minh chứng | **PASS** | `QE-226` (`BE #167`, `FE #79`) đã bổ sung `GET /api/v1/review/evidences/events` sửa triệt để lỗi `403` cho tài khoản `CLASS_REPRESENTATIVE` thuần; giữ nguyên chặn tự duyệt `QE-43` (`BE #151`, `FE #74`). | Full-mode `e2e:live` xác nhận `0` lỗi `403` cho BCS thuần (`5/5 PASS`). |
| UC021 | Lịch sử hoạt động và điểm danh | **PASS** | Giữ triển khai hiện có. | Đúng dữ liệu riêng của SV, bộ lọc, phân trang và trạng thái của ảnh đã chuyển kho. |
| UC022 | Nộp và theo dõi khiếu nại vòng một | **PASS** | Giữ triển khai hiện có. | Kiểm thời hạn và chặn nộp trùng. Chuyển đúng tuyến xử lý, kể cả luồng waiver. |
| UC023 | Nộp phúc khảo vòng hai | **PASS** | Giữ triển khai hiện có. | Chỉ được phúc khảo khi đúng trạng thái và trong hạn. |
| UC024 | Giải quyết khiếu nại và cập nhật kết quả | **PASS** | Giữ triển khai hiện có. | CVHT/Owner xử lý đúng phạm vi. Cập nhật kết quả điểm danh/chế tài nhất quán và có audit. |
| UC025 | Nhập dữ liệu sinh viên | **PASS** | Giữ luồng import. Việc gửi thư kích hoạt thật theo dõi ở X02. | Tải mẫu, xem trước lỗi dòng, import thành công và giữ số 0 đầu của MSSV. Kiểm re-import an toàn. |
| UC026 | Nhập danh mục khoa, ngành, chương trình và lớp | **PASS** | Giữ triển khai hiện có. | Kiểm mẫu CSV/XLSX, quan hệ cha, báo lỗi dòng và xác nhận ghi. |
| UC027 | Xuất CSV/XLSX hoạt động và điểm danh | **PASS** | Giữ triển khai hiện có. | Xuất đúng quyền/phạm vi và bộ lọc, mở được file tiếng Việt, đối soát số dòng và cột cho phép. |
| UC028 | Ghi và tra cứu audit | **PASS** | Giữ triển khai hiện có. Giám sát chủ động ở X05. | Admin lọc và đọc được audit. Các ghi nhận đúng người/thao tác/thời gian và giữ tính append-only. |
| UC029 | Lưu trữ và dọn ảnh minh chứng theo hạn | **PASS trên VPS (Đóng `G7`/`G9`; `A-BKP-05` tạm hoãn)** | `QE-206` (`BE #166`), `QE-223` (`BE #169`) và `QE-228` (`BE #172`) đã đưa backup/restore 2-store (`evidence` + `evidence-archive`), `BACKUP_OFFHOST_HOOK` và cron `*/10` + logrotate chạy thật trên VPS; diễn tập Lần 3 (`20270101T130449Z`, `4s` backup / `8s` restore, `25/25` bảng, `SHA256SUMS` 2-store) đạt và đã bật `APP_RETENTION_ENABLED=true`. | Còn tạm hoãn đích lưu trữ ngoài máy chủ bên thứ 3 (`A-BKP-05`) ngoài phạm vi Sprint 4 (`BACKUP_OFFHOST_HOOK` đã sẵn sàng). |

## Nhóm bổ sung X01–X05

| ID | Chức năng | Trạng thái | Cần sửa hoặc cấu hình gì | Điều kiện chốt |
| --- | --- | --- | --- | --- |
| X01 | Thông báo trong ứng dụng | **PASS** | Giữ triển khai hiện có. Đo hàng đợi và độ trễ ở X05 nếu thuộc ngưỡng vận hành đã chốt. | Thông báo đúng người, đánh dấu đọc một/tất cả và xử lý lại tác vụ nền an toàn. |
| X02 | Quên mật khẩu và gửi thư kích hoạt/reset | **PASS LIVE VPS (`01/01/2027`)** | **Đã đóng LIVE trên VPS (`QE-225`, `BE #168` `dc42974` + cấu hình `01/01/2027`):** Resend domain `qnuevents.cuog-hub.me` `Verified` (`ap-northeast-1`, 4 bản ghi DNS Namecheap), đã bật `APP_MAIL_PROVIDER=smtp` (`APP_MAIL_FROM=no-reply@qnuevents.cuog-hub.me`, `smtp.resend.com:587`, `TLSv1.3 Verify return code: 0`), backend `healthy` (`restarts=0`, `0` bí mật lộ `R7`). | Có thể thử thêm nhận thư thật luồng quên mật khẩu trên hộp thư QNU khi diễn tập bảo vệ. |
| X03 | Đổi mật khẩu và bắt buộc đổi | **PASS** | Giữ kiểm tra `must_change_password` phía backend và điều hướng FE. | Tài khoản bắt buộc đổi bị chặn API nghiệp vụ trước khi đổi. Sau đổi, phiên cũ bị thu hồi theo chính sách. |
| X04 | Tra cứu danh mục cho biểu mẫu | **PASS** | Giữ triển khai hiện có. | Danh mục lớp, loại hoạt động và khoa được lấy từ API phù hợp quyền. |
| X05 | Healthcheck, triển khai, giám sát và quay lại bản cũ | **PASS triển khai VPS (`01/01/2027`)** | `QE-227` (`FE #78`, `BE #171`) & `QE-228` (`BE #172`, `FE #80`): `/actuator/health/readiness` đã gồm `readinessState,db` (`200 {"status":"UP"}` live trên `https://qnuevents.cuog-hub.me`), FE non-root `nginxinc/nginx-unprivileged` `:8080` + SHA256 pin + Trivy CI, cấu hình `deploy/vps/*` trong git, `ufw` active (`22/80/443`, `soa-market` `18/18 healthy`, không reboot), cron `*/10` + logrotate + `e2e:live`. | Đã xác minh trên VPS live `21980d1` / `9c20bbf` (xem [`deployment-rehearsal-record.md`](../ops/deployment-rehearsal-record.md) §4). Còn giữ ngoài phạm vi Sprint 4: kho off-host bên thứ 3 (`A-BKP-05`) và kênh cảnh báo bên ngoài. |

## Checklist bàn giao

- [x] Cài đặt adapter gửi email thật `SmtpEmailSender` (`QE-225`, `BE #168`) **và kích hoạt LIVE trên VPS qua Resend SMTP (`qnuevents.cuog-hub.me` `Verified`, `TLSv1.3 OK`, `01/01/2027`)**.
- [ ] Xác nhận chính sách dữ liệu GPS/ảnh và cập nhật nội dung thông báo trước thao tác (`UC016`/`UC017`).
- [ ] Thêm `https://qnuevents.cuog-hub.me` vào Authorized JavaScript origins trên Google Cloud Console (`UC001`/`Q-AUTH-03`) và chạy lại `LIVE_READONLY=1 e2e:live` + thử đăng nhập Google QNU.
- [ ] Chạy kiểm thử QR, GPS, nộp ảnh và offline trên điện thoại thật qua HTTPS (`UC015`/`UC016`/`UC017`/`UC019`).
- [x] Đưa bản sửa ops `QE-206` (`BE #166`) + 2-store backup `QE-223` (`BE #169`) lên VPS live, cài cron `*/10` + logrotate, diễn tập khôi phục Lần 3 (`4s` backup / `8s` restore) và bật `APP_RETENTION_ENABLED=true` + `ufw` (`QE-228`). *(Tạm hoãn đích off-host bên thứ 3 `A-BKP-05`, hook `BACKUP_OFFHOST_HOOK` đã sẵn sàng.)*
- [x] Tối ưu & đo lại SLA tranh suất `G6` (`QE-224`, `BE #170`: `p95 = 709 ms`, `0%` lỗi, `0` overbooking), chạy full-mode `e2e:live` (`5/5 PASS`) và live read-only smoke trên `https://qnuevents.cuog-hub.me`.
- [x] Cập nhật báo cáo truy vết, diễn tập, hiệu năng và Jira change log cùng cặp SHA phát hành `BE 21980d1` / `FE 9c20bbf`, công khai trung thực các hạng mục hạ tầng ngoài còn mở (`R1`).

## Rà lại theo góc nhìn kỹ thuật trước khi phát hành

Đối chiếu lại `main` trên GitHub, BE `8b7aa62` và FE `e4a83f9`. Phần dưới ghi những việc có căn cứ nên làm, kèm phạm vi. Chưa sửa code sản phẩm trong lượt rà này.

### Những điểm nên thay đổi

| Ưu tiên | Chỗ cần thay đổi | Làm cụ thể và cách chốt |
| --- | --- | --- |
| Trước production | **X02 – Gửi email thật** | Dùng cổng `EmailSender` sẵn có để thêm dịch vụ gửi thật. Giữ câu trả lời chung của nút Quên mật khẩu để không tiết lộ tài khoản. Cấu hình địa chỉ gửi, đặt thời hạn chờ dịch vụ mail và ghi nhận gửi thất bại mà không ghi link đặt lại mật khẩu vào log. Thử nhận thư thật, thử link hết hạn/dùng lại và thử lúc nhà cung cấp lỗi. Hiện `PasswordService` vẫn gọi adapter ghi file trong release. |
| Trước khi chốt hậu kiểm GPS | **UC008, UC016, UC019 – Xem các lượt GPS có độ chính xác thấp** | Backend đã lưu cờ theo `REQ-ATT-007`. Khi rà API và màn người tham gia, chưa tìm thấy chỗ hiển thị cho người có quyền đối soát. Chốt với nhóm ai được xem rồi thêm hiển thị trong màn đã có, chỉ trả cờ và lý do cần thiết. Giữ kết quả điểm danh theo chính sách hiện hành. Test phía backend rằng chỉ người đúng phạm vi xem được và xác nhận ca độ chính xác thấp vẫn hiện kết quả đúng. Nếu quy trình hậu kiểm đã được duyệt ở một kênh khác, ghi kênh đó và thử trước khi thêm UI. |
| Trước khi dùng dữ liệu thật | **UC016, UC017, UC019 – Nói rõ dữ liệu nào được lưu** | GPS online và offline hiện lưu tọa độ vào bảng điểm danh. Chốt ai có thể truy cập và cần giữ tọa độ bao lâu trước khi viết thông báo. Với ảnh, sửa mốc 150 ngày để phân biệt thời gian ảnh còn xem trong app với chuyển kho và ngoại lệ khiếu nại. Nếu chính sách yêu cầu xóa hoặc rút gọn tọa độ sau một thời hạn, bổ sung thực thi và kiểm thử theo quyết định đã duyệt. |
| Nên sửa khi làm tiếp UC019 | **Giữ trạng thái hàng chờ đúng tài khoản và sự kiện** | Mã đọc IndexedDB đã lọc theo tài khoản. Ở lớp UI, `useOfflineQueue` vẫn dùng mảng đã tải trước đó trong lúc tải phiên mới và lượt tải cũ có thể hoàn tất muộn. Nên ràng buộc kết quả hiển thị theo tài khoản/sự kiện đang mở và bỏ kết quả tải đã lỗi thời. Rà mã cho thấy rủi ro trạng thái cũ thoáng xuất hiện. Chưa xác nhận sự cố trên bản chạy thật. |
| Trước production | **UC029, X05 – Khôi phục và kiểm tra trạng thái hệ thống** | Đưa bản sửa backup hai kho từ QE-206 vào release, thử khôi phục từ bản sao ngoài máy chủ. Nếu “sẵn sàng” nghĩa là dùng được nghiệp vụ, đưa PostgreSQL vào phép kiểm của Docker. Lần thử local cho thấy đường kiểm tra tổng trả 503 khi DB tắt, còn readiness trả 200. Thử thêm cảnh báo và quay lại bản trước trên staging. |
| Nên làm trước khi mở rộng | **X01 – Cảnh báo khi thông báo gửi thất bại lâu** | Outbox đã có thử lại và trạng thái lỗi cuối, có kiểm thử. Cần người vận hành nhận cảnh báo khi có bản ghi lỗi cuối hoặc hàng đợi tồn đọng và có cách xử lý từng bản ghi. Giữ thiết kế gửi thông báo hiện có. |
| Làm khi có số đo | **Tốc độ FE, tải đăng ký và tác vụ nặng** | Bản build local có một tệp JS chính khoảng 1,34 MB trước nén, router nhập sẵn cả màn admin/import/export. Đo thời gian tải trên điện thoại và mạng chậm rồi cân nhắc chỉ tải màn nặng khi cần. Với quota và polling người tham gia, đo tải lại trước khi thay cơ chế khóa DB hoặc tần suất hỏi API. |

### Rà đủ các nhóm chức năng

| Nhóm | Mã đã đối chiếu | Kết luận hành động |
| --- | --- | --- |
| Tài khoản và phiên | UC001–UC003, X02–X03 | Giữ đăng nhập nội bộ, phân quyền và thu hồi phiên hiện tại. Cấu hình Google QNU và bổ sung gửi mail thật. |
| Sự kiện và danh mục tra cứu | UC004–UC009, UC013, X04 | Giữ quy tắc tạo/sửa/xóa/preview/publish, lọc theo quyền, version và cấu hình quota từ server. Nếu đưa cờ GPS vào hậu kiểm, mở rộng màn người tham gia đang có. |
| Giữ suất, danh sách chờ và no-show | UC010–UC012, UC014 | Giữ khóa quota, FIFO và mốc nghiệp vụ hiện hành. Đo lại tải, kiểm giờ chạy no-show khi đổi môi trường. |
| Điểm danh, ảnh và offline | UC015–UC020 | Giữ cơ chế QR/GPS, giới hạn lượt thử, chống trùng và kiểm quyền ảnh. Ưu tiên cờ hậu kiểm, chính sách dữ liệu và trạng thái UI hàng chờ. Duyệt ảnh đã cập nhật kết quả cho sinh viên. Thông báo riêng khi duyệt ảnh có thể để sau nếu nhóm muốn, vì SRS yêu cầu hiển thị kết quả. |
| Lịch sử và khiếu nại | UC021–UC024 | Giữ quy trình hai vòng, dữ liệu riêng và lịch sử quyết định. Đã có thông báo kết quả khiếu nại qua outbox. Chưa phát hiện việc phải viết lại luồng này. |
| Nhập/xuất dữ liệu và audit | UC025–UC028 | Giữ các luồng import mẫu/xem trước/xác nhận và export theo phạm vi. QA dùng dữ liệu tổng hợp để test tải và đối soát. Chưa thấy lý do tách thành hệ thống báo cáo riêng. |
| Retention, thông báo và vận hành | UC029, X01, X05 | Đưa bản sửa backup vào release, diễn tập off-host, kiểm readiness và cảnh báo. Kết quả local được ghi riêng. |

**Kiểm tra trong lượt rà này:** Vitest trên FE release cho `OfflineSyncEngine`, `offlineQueueDb`, `AdminExportPage` và `EventParticipantsPage` đạt **26/26**. Đây là các ca sẵn có. Điểm mới về UI hậu kiểm GPS và trạng thái hàng chờ đến từ đọc mã. Chưa chạy các ca đó ở staging trong lượt này.

**Mã dùng để đối chiếu:** [Lưu GPS online](https://github.com/GMIOS25/QNU-Events-BE/blob/8b7aa62/src/main/java/vn/edu/qnu/events/attendance/AttendanceService.java#L1113) · [Lưu GPS offline](https://github.com/GMIOS25/QNU-Events-BE/blob/8b7aa62/src/main/java/vn/edu/qnu/events/attendance/OfflineSyncService.java#L697) · [API người tham gia](https://github.com/GMIOS25/QNU-Events-BE/blob/8b7aa62/src/main/java/vn/edu/qnu/events/event/EventParticipantsService.java#L51) · [State hàng chờ](https://github.com/GMIOS25/QNU-Events-FE/blob/e4a83f9/src/features/attendance/offline/useOfflineQueue.ts#L136) · [Luồng gửi mail](https://github.com/GMIOS25/QNU-Events-BE/blob/8b7aa62/src/main/java/vn/edu/qnu/events/auth/PasswordService.java#L169) · [Outbox](https://github.com/GMIOS25/QNU-Events-BE/blob/8b7aa62/src/main/java/vn/edu/qnu/events/outbox/OutboxPoller.java#L73)


## Tài liệu đối chiếu

- Báo cáo Production Readiness (tài liệu audit lưu riêng).
- Biên bản kiểm thử UC029 trên Docker local (lưu riêng cùng bằng chứng audit).
- [Runbook sao lưu và khôi phục trong repo](../ops/backup-restore-runbook.md).
