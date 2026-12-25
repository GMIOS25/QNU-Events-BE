# QNU-Events — Các việc cần sửa và kiểm thử theo use case

Tài liệu này dùng để theo dõi việc chốt **toàn bộ UC001–UC029 và X01–X05** từ báo cáo audit. Trạng thái kế thừa từ đợt audit BE `8b7aa62` và FE `e4a83f9`, có cập nhật kết quả mới cho UC029. Các mục `PASS` có bằng chứng trong phạm vi được audit. Khi chuẩn bị bàn giao, chạy regression theo bản release mới và lưu bằng chứng cùng commit.

## Làm theo thứ tự này

1. **Cài đặt đăng nhập bằng Google (UC001).** Dùng tài khoản Google sẵn có để vào Google Cloud Console, tạo project QNU-Events và tạo OAuth Client ID loại Web application. Thêm địa chỉ web HTTPS vào danh sách được phép, điền Client ID vào `GOOGLE_CLIENT_ID` rồi build lại frontend. Code đăng nhập đã có. Chốt khi email QNU đã được cấp tài khoản đăng nhập thành công và vào đúng vai trò.
2. **Mở bản thử của QNU-Events trên một địa chỉ HTTPS.** Tạo tài khoản sinh viên và ban tổ chức để test. Với Google Login, dùng một email QNU đã được tạo tài khoản sẵn trong QNU-Events. Kiểm tra email đó vào được, còn Gmail cá nhân và email QNU chưa được tạo tài khoản thì bị từ chối.
3. **Bổ sung gửi email thật khi quên mật khẩu (X02).** Backend hiện chỉ ghi nội dung thư ra file. Cần viết thêm phần gửi thư qua dịch vụ được chọn, sau đó cấu hình tài khoản hoặc API key và địa chỉ người gửi được phép. Chốt khi hộp thư QNU thử nhận được email và link đặt lại mật khẩu dùng đúng một lần.
4. **Đưa bản sửa sao lưu ảnh lên bản thử và khôi phục thử.** **UC029 đã test đạt trên máy local**. Việc còn lại là sao lưu DB và cả hai kho ảnh sang một nơi **ngoài máy chủ**, rồi lấy bản sao đó khôi phục trên bản thử. Sau khi kiểm tra xong mới bật tự động chuyển ảnh cũ trên môi trường dùng thật.
5. **Đo lại lúc nhiều người cùng đăng ký và thử xử lý sự cố.** Chạy ca 50 người tranh 10 suất, kiểm tra tốc độ và số suất. Thử cảnh báo khi dịch vụ lỗi và thử quay về bản trước nếu triển khai có vấn đề (**UC010, X05**).

**Chốt hai chức năng trên:** UC001 cần cấu hình và chạy thử. X02 cần thêm code gửi mail, cấu hình và chạy thử. Xong hai việc này vẫn còn X05: kiểm tra triển khai, cảnh báo, khôi phục và quay lại bản cũ trên máy chủ thử.

Các dòng `PASS` bên dưới đã có bằng chứng kiểm thử theo báo cáo. Chạy lại khi chuẩn bị demo hoặc phát hành.

## UC001–UC029

| ID | Chức năng | Trạng thái | Cần sửa hoặc cấu hình gì | Điều kiện chốt |
| --- | --- | --- | --- | --- |
| UC001 | Đăng nhập nội bộ và qua Google QNU | **PARTIAL** | Mã đã có. Cấu hình OAuth Client ID cho đúng origin HTTPS trong Google Cloud Console. Đặt `GOOGLE_CLIENT_ID` cho staging và build lại FE để nhận giá trị. Chuẩn bị một tài khoản QNU đã được cấp quyền trong hệ thống. | Thử đăng nhập nội bộ và Google trên staging. Email QNU đang hoạt động vào đúng vai trò. Gmail cá nhân và email QNU chưa được cấp tài khoản bị từ chối. |
| UC002 | Quản trị tài khoản, phân quyền và phân công lớp | **PASS** | Chưa có sửa code bắt buộc. Phần gửi liên kết email theo dõi ở X02. | Regression với admin cấp/gỡ quyền, khóa/mở khóa, phân công BCS/CVHT và kiểm tra phiên cũ sau khi thu hồi quyền. |
| UC003 | Đăng xuất và kết thúc phiên | **PASS** | Giữ triển khai hiện có. | Đăng xuất thiết bị hiện tại và đăng xuất tất cả. Các phiên đã thu hồi không gọi được API bảo vệ. |
| UC004 | Tạo, xem trước và công bố sự kiện | **PASS** | Giữ triển khai hiện có. | Owner tạo nháp, preview và publish. Chặn trường hợp chưa preview hoặc version cũ. |
| UC005 | Sửa sự kiện | **PASS** | Giữ triển khai hiện có. | Owner sửa được trường cho phép. Người ngoài phạm vi và thay đổi trường đã khóa bị từ chối. |
| UC006 | Xóa sự kiện nháp | **PASS** | Giữ triển khai hiện có. | Xóa đúng nháp đủ điều kiện. Sự kiện đã công bố đi theo luồng hủy. |
| UC007 | Lịch sự kiện tuần và tháng | **PASS** | Giữ triển khai hiện có. | SV, CVHT và Owner thấy lịch đúng phạm vi và múi giờ. |
| UC008 | Quản lý vòng đời sự kiện và theo dõi người tham gia | **PASS** | Giữ triển khai hiện có. | Kiểm tra chuyển trạng thái hợp lệ, hủy sự kiện, lọc/phân trang người tham gia theo quyền. |
| UC009 | Tìm và xem chi tiết sự kiện | **PASS** | Giữ triển khai hiện có. | Tìm kiếm, lọc, phân trang, dữ liệu rỗng và giới hạn sự kiện theo đối tượng. |
| UC010 | Đăng ký giữ suất và phân pool | **PASS chức năng** | Chưa chốt việc tối ưu code. Đo lại cổng G6. Lượt đo cũ ở 50 người tranh 10 suất có p95 là 2.002 ms, vượt ngưỡng 2.000 ms. | Chạy lại cùng tải trên staging, p95 ≤ 2.000 ms và p99 ≤ 5.000 ms. Kiểm tra đúng quota, không trùng đăng ký và thứ tự chờ. Chỉ tối ưu nếu số đo mới còn vượt. |
| UC011 | Hủy đăng ký và tự đôn danh sách chờ | **PASS** | Giữ triển khai hiện có. | Kiểm mốc hủy 12 giờ theo trạng thái, trả suất và đôn đúng thứ tự. |
| UC012 | Tra cứu trạng thái và vị trí chờ | **PASS** | Giữ triển khai hiện có. | Vị trí cập nhật đúng sau khi có người hủy hoặc được đôn. UI phân biệt chờ với suất đã xác nhận. |
| UC013 | Cấu hình đối tượng, quota và phương thức điểm danh | **PASS** | Giữ triển khai hiện có. | Validate pool, đối tượng và cửa sổ điểm danh ở cả form và backend. |
| UC014 | Chế tài no-show và gỡ chế tài | **PASS** | Chưa có sửa code bắt buộc. Kiểm tra cấu hình tác vụ no-show trên staging. | Job áp chế tài đúng thời điểm. Luồng waiver và gỡ thủ công có quyền và audit. |
| UC015 | Điểm danh QR động | **PARTIAL** | Chưa có bằng chứng cần sửa code. Cần web HTTPS và camera điện thoại thật. | SV đã đăng ký quét mã còn hạn trong giờ điểm danh và thấy kết quả sau khi tải lại trang. Mã hết hạn sau cả thời gian ân hạn bị từ chối và không ghi điểm danh. Giữ bằng chứng hai ca. |
| UC016 | Điểm danh GPS | **PARTIAL** | Bổ sung thông báo phía trên nút lấy vị trí ở FE `src/features/attendance/index.tsx`. Nêu mục đích, ai có quyền xem và thời hạn lưu theo chính sách GPS đã xác nhận. Chưa có bằng chứng phải sửa logic tính khoảng cách. | Trên điện thoại qua HTTPS: trong bán kính được ghi nhận, ngoài bán kính bị từ chối, không cấp quyền/không lấy được vị trí thì báo lỗi. Nội dung thông báo phải xuất hiện trước khi lấy vị trí. |
| UC017 | Nộp ảnh minh chứng và nộp hộ | **PARTIAL** | Sửa thông báo lưu ảnh ở FE `src/features/evidence/ImageUploader.tsx` và `ProxyEvidenceUploader.tsx`. Nêu mốc 150 ngày áp dụng cho ảnh online, ngoại lệ khiếu nại và việc chuyển kho. Chưa có bằng chứng phải sửa API upload. | Qua HTTPS trên điện thoại: nộp cho mình và nộp hộ đúng người, kết quả `PENDING`. Ảnh không hợp lệ/nộp quá hạn bị từ chối. Mất mạng thì báo lỗi hoặc `Chờ đồng bộ` theo phạm vi hỗ trợ, chỉ báo `PENDING` sau khi server nhận ảnh. |
| UC018 | Giới hạn lượt thử và chống điểm danh trùng | **PASS** | Giữ triển khai hiện có. | Kiểm tra số lượt thử, trạng thái sau tải lại trang và không tạo điểm danh trùng khi gửi lại. |
| UC019 | Điểm danh ngoại tuyến và đồng bộ | **PARTIAL** | Đã có hàng đợi IndexedDB và kiểm thử. Ưu tiên kiểm thiết bị thật. Chốt phạm vi mở app khi đang offline theo SRS trước khi quyết định có cần bổ sung cơ chế tải app offline. | Test QR/GPS/ảnh theo luồng hỗ trợ. Mất mạng → lưu đúng tài khoản → có mạng lại → đồng bộ. Kiểm reload sau khi đã lưu, hết phiên, đổi tài khoản, retry/trùng và hết cửa sổ 24 giờ. |
| UC020 | Xem và duyệt minh chứng | **PASS** | Giữ bản sửa chặn tự duyệt đã có trên release. | BCS duyệt/từ chối đúng lớp. Không tự duyệt hoặc mở ảnh ngoài phạm vi. |
| UC021 | Lịch sử hoạt động và điểm danh | **PASS** | Giữ triển khai hiện có. | Đúng dữ liệu riêng của SV, bộ lọc, phân trang và trạng thái của ảnh đã chuyển kho. |
| UC022 | Nộp và theo dõi khiếu nại vòng một | **PASS** | Giữ triển khai hiện có. | Kiểm thời hạn và chặn nộp trùng. Chuyển đúng tuyến xử lý, kể cả luồng waiver. |
| UC023 | Nộp phúc khảo vòng hai | **PASS** | Giữ triển khai hiện có. | Chỉ được phúc khảo khi đúng trạng thái và trong hạn. |
| UC024 | Giải quyết khiếu nại và cập nhật kết quả | **PASS** | Giữ triển khai hiện có. | CVHT/Owner xử lý đúng phạm vi. Cập nhật kết quả điểm danh/chế tài nhất quán và có audit. |
| UC025 | Nhập dữ liệu sinh viên | **PASS** | Giữ luồng import. Việc gửi thư kích hoạt thật theo dõi ở X02. | Tải mẫu, xem trước lỗi dòng, import thành công và giữ số 0 đầu của MSSV. Kiểm re-import an toàn. |
| UC026 | Nhập danh mục khoa, ngành, chương trình và lớp | **PASS** | Giữ triển khai hiện có. | Kiểm mẫu CSV/XLSX, quan hệ cha, báo lỗi dòng và xác nhận ghi. |
| UC027 | Xuất CSV/XLSX hoạt động và điểm danh | **PASS** | Giữ triển khai hiện có. | Xuất đúng quyền/phạm vi và bộ lọc, mở được file tiếng Việt, đối soát số dòng và cột cho phép. |
| UC028 | Ghi và tra cứu audit | **PASS** | Giữ triển khai hiện có. Giám sát chủ động ở X05. | Admin lọc và đọc được audit. Các ghi nhận đúng người/thao tác/thời gian và giữ tính append-only. |
| UC029 | Lưu trữ và dọn ảnh minh chứng theo hạn | **PASS local. Chưa chốt vận hành** | Đã sửa backup/restore hai kho, kiểm checksum, đặt quyền file khôi phục `600` và đổi cron mẫu sang 10 phút ở worktree QE-206. Bản sửa chưa commit tại lúc ghi nhận. Chưa có bằng chứng cần sửa logic retention Java. | Đã đạt 12/12 IT và backup/restore thật 3 ảnh + 3 bản ghi local. Để chốt production, đưa bản sửa vào release, khôi phục từ bản sao ngoài máy chủ trên staging, đo RPO ≤ 15 phút và RTO ≤ 4 giờ, ký biên bản rồi mới bật retention ở môi trường đích. |

## Nhóm bổ sung X01–X05

| ID | Chức năng | Trạng thái | Cần sửa hoặc cấu hình gì | Điều kiện chốt |
| --- | --- | --- | --- | --- |
| X01 | Thông báo trong ứng dụng | **PASS** | Giữ triển khai hiện có. Đo hàng đợi và độ trễ ở X05 nếu thuộc ngưỡng vận hành đã chốt. | Thông báo đúng người, đánh dấu đọc một/tất cả và xử lý lại tác vụ nền an toàn. |
| X02 | Quên mật khẩu và gửi thư kích hoạt/reset | **PARTIAL** | **Cần sửa backend.** Giữ `FileEmailSender` cho demo/dev. Thêm adapter gửi thật dùng cổng `EmailSender` qua SMTP hoặc API của nhà cung cấp được duyệt. Cấu hình tài khoản hoặc API key, địa chỉ gửi được phép và URL frontend đích qua môi trường. | Bấm Quên mật khẩu và phát liên kết admin trên staging. Thư đến hộp thư trường test, link mở đúng trang, sử dụng được một lần trong hạn. Kiểm lỗi gửi và bảo đảm token không bị ghi ra log. |
| X03 | Đổi mật khẩu và bắt buộc đổi | **PASS** | Giữ kiểm tra `must_change_password` phía backend và điều hướng FE. | Tài khoản bắt buộc đổi bị chặn API nghiệp vụ trước khi đổi. Sau đổi, phiên cũ bị thu hồi theo chính sách. |
| X04 | Tra cứu danh mục cho biểu mẫu | **PASS** | Giữ triển khai hiện có. | Danh mục lớp, loại hoạt động và khoa được lấy từ API phù hợp quyền. |
| X05 | Healthcheck, triển khai, giám sát và quay lại bản cũ | **PARTIAL. Đã thử local** | Cấu hình đường kiểm tra sẵn sàng để báo lỗi khi mất PostgreSQL. Bản local đang cho kết quả health tổng 503 nhưng readiness vẫn 200 khi tắt DB thử. Đường readiness này đang được Compose staging dùng để kiểm tra backend. Chuẩn bị máy chủ thử HTTPS, sao lưu ngoài máy và đầu mối nhận cảnh báo. | Khi mất DB thử, readiness phải báo lỗi và báo sẵn sàng trở lại khi DB có lại. Trên staging, thử đăng nhập và mở dữ liệu qua HTTPS, thử cảnh báo, restore UC029 từ kho ngoài máy và thử quay về bản trước. Lưu bằng chứng cùng cặp commit. |

## Checklist bàn giao

- [ ] Tích hợp gửi mail thật và chứng minh thư đến hộp thư QNU test.
- [ ] Xác nhận chính sách dữ liệu GPS/ảnh và cập nhật nội dung trước thao tác.
- [ ] Cấu hình Google OAuth đúng origin staging và chạy những ca đăng nhập được phép và bị từ chối.
- [ ] Chạy QR, GPS, nộp ảnh và offline trên điện thoại qua HTTPS.
- [ ] Đưa bản sửa ops QE-206 vào release, rồi diễn tập restore staging từ kho off-host.
- [ ] Đo lại SLA tranh suất, chạy smoke và rollback staging.
- [ ] Cập nhật báo cáo cùng cặp SHA, thiết bị, môi trường, kết quả và bằng chứng. Công khai các cổng vận hành còn mở khi chốt demo.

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
