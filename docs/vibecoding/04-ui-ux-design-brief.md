# 04 · UI/UX Design Brief · QNU Events

> **Bộ tài liệu Vibe Coding (6/6):** [01 PRD](01-prd.md) · [02 TRD](02-trd.md) · [03 App Flow](03-app-flow.md) · **04 UI/UX Brief** · [05 Backend Schema](05-backend-schema.md) · [06 Implementation Plan](06-implementation-plan.md)
>
> **Nguồn (đã đọc trực tiếp):** FE hiện có tại `c:\Workspaces\QNU-Events-FE` — `src/index.css`, `index.html`, `src/app/Layout.tsx`, `src/components/{Button,Field,StatusBadge,ErrorBanner,EmptyState,Toast,ConfirmDialog}.tsx`, `src/features/events/EventsPage.tsx`; SRS `NFR-QUAL-005/006/007`, `NFR-SAFE-001/007`, `NFR-SEC-011`, `OTH-I18N-001/002`; [`mvp-architecture-and-boundaries.md`](../architecture/mvp-architecture-and-boundaries.md) §3.3, §6.
>
> **Figma tham chiếu (con người đối chiếu):** <https://www.figma.com/design/HX4313AoLQX4zNidDz2Ixo/QNU-Event---Attendance-MVP> (file `QNU-Event---Attendance-MVP`, frame `QNU / Admin CRUD`). **Tài liệu này KHÔNG được dựng từ việc đọc Figma** (không truy cập được trong phiên soạn) mà từ code FE thực tế + SRS; các điểm lệch Figma ↔ code đã ghi trong repo được nêu ở §10. Khi Figma và brief mâu thuẫn, **hỏi người phụ trách UI** thay vì tự chọn.
>
> **Nhãn:** `✅ Đã có trong FE` · `🔲 Cần bổ sung` · `[Assumption]` chưa duyệt (`R11`).

---

## 1. Định hướng thiết kế

| Mục | Quyết định |
|---|---|
| **Phong cách** | **Sạch, nghiêm túc, thân thiện – "công cụ của nhà trường"**: nền sáng xanh nhạt, thẻ trắng bo góc lớn, viền mảnh, bóng rất nhẹ. Không trang trí thừa; ưu tiên rõ ràng của **trạng thái** hơn thẩm mỹ. |
| **Giọng điệu** | Tiếng Việt có dấu, xưng "bạn", câu ngắn, nói rõ **hậu quả** của hành động (vd. "Bạn chưa có suất chính thức"). Không biệt ngữ kỹ thuật với sinh viên. |
| **Nguyên tắc UX** | (1) **Rõ kết quả:** luôn phân biệt Đã đăng ký / Danh sách chờ / Chờ đồng bộ / Chờ duyệt / Đã ghi nhận / Bị từ chối. (2) **Ít thao tác** cho sinh viên. (3) **Chống nhầm** cho quản trị (xác nhận, hiển thị đối tượng/hậu quả). (4) **Không báo thành công trước server.** (5) **Mobile-first** cho sinh viên; **desktop-first** cho Ban tổ chức/Quản trị. |
| **Người dùng ưu tiên** | Sinh viên trên điện thoại, mạng yếu, thao tác trong đám đông (quét QR) ⇒ nút lớn, ít chữ, trạng thái tải rõ. |

---

## 2. Bảng màu (Design Tokens)

### 2.1 Token thương hiệu — **đã có** (`src/index.css`, khớp Figma `QNU / Admin CRUD`)

| Token (CSS var) | Hex | Vai trò |
|---|---|---|
| `--qnu-canvas` | `#F3F8FC` | Nền trang |
| `--qnu-surface` | `#FFFFFF` | Thẻ, bảng, form, modal |
| `--qnu-border` | `#DCE5EE` | Viền, đường kẻ |
| `--qnu-text` | `#25435E` | Chữ chính |
| `--qnu-muted` | `#73899B` | Chữ phụ, nhãn nhóm menu, placeholder |
| `--qnu-primary` | `#0789B7` | Hành động chính, liên kết, mục menu đang chọn |
| `--qnu-primary-hover` | `#087DB4` | Hover của primary |
| `--qnu-soft` | `#E5F4FC` | Nền nhấn nhẹ (mục menu active, thẻ vai trò) |
| `--qnu-danger` | `#B64D40` | Hành động nguy hiểm/lỗi thương hiệu |

> **Lưu ý tương phản (WCAG AA — `NFR-QUAL-006`):** `#73899B` trên `#FFFFFF` ≈ 3,5:1 → **chỉ dùng cho chữ ≥ 18px hoặc nhãn phụ không thiết yếu**; thông tin quan trọng dùng `--qnu-text`. Chữ trắng trên `#0789B7` ≈ 4,0:1 → với nút `size=sm` (12px) cần đậm (`font-medium`/`semibold`) hoặc dùng `md` trở lên; **phải đo lại bằng công cụ** trước khi chốt (chưa đo trong phiên soạn).

### 2.2 Màu ngữ nghĩa cho trạng thái — **đã có** trong `StatusBadge` (Tailwind palette)

| Trạng thái | Nền / Chữ / Viền | Biểu tượng (lucide) | Nhãn |
|---|---|---|---|
| `DRAFT` | `slate-100 / slate-700 / slate-300` | `FileEdit` | Bản nháp |
| `PUBLISHED` | `emerald-50 / emerald-800 / emerald-200` | `CheckCircle2` | Đã công bố |
| `CANCELLED` | `red-50 / red-800 / red-200` | `XCircle` | Đã hủy |
| `REGISTERED` | `blue-50 / blue-800 / blue-200` | `Clock` | Đã đăng ký |
| `WAITING_LIST` | `violet-50 / violet-800 / violet-200` | `Clock` | Danh sách chờ |
| `NO_SHOW` | `rose-50 / rose-800 / rose-200` | `AlertCircle` | Vắng mặt (no-show) |
| `ACCEPTED` | `emerald-50 / emerald-800 / emerald-200` | `CheckCircle2` | Đã điểm danh |
| `NOT_CHECKED_IN` | `amber-50 / amber-800 / amber-200` | `Clock` | Chưa điểm danh |
| `ATTENDED` | `teal-50 / teal-800 / teal-200` | `CheckCircle2` | Đã tham gia |
| `ABSENT` | `amber-50 / amber-800 / amber-200` | `AlertCircle` | Vắng mặt |
| `ACTIVE` / `LOCKED` | `green` / `rose` | `CheckCircle2` / `XCircle` | Hoạt động / Đã khóa |

### 2.3 Trạng thái **cần thêm** (🔲S2/S3) `[Đề xuất màu — chưa có trong Figma]`

| Trạng thái | Gợi ý | Biểu tượng | Nhãn |
|---|---|---|---|
| Attendance `PENDING` (Evidence chờ duyệt) | `amber` | `Hourglass` | **Chờ duyệt** |
| Attendance `REJECTED` | `red` | `XCircle` | **Bị từ chối** |
| Offline `PENDING_SYNC` | `sky` | `CloudOff` | **Chờ đồng bộ** |
| Offline `REJECTED_SERVER` | `red` | `AlertTriangle` | **Đồng bộ thất bại** |
| Proxy attendance | `indigo` + nhãn phụ | `Users` | **Điểm danh thay** |
| Appeal `PENDING` / `ACCEPTED` / `REJECTED` / `EXPIRED` | `amber` / `emerald` / `red` / `slate` | `MessageSquareWarning` / `CheckCircle2` / `XCircle` / `Clock` | Đang xử lý / Được chấp nhận / Bị bác / Hết hạn |
| Cờ GPS `Suspicious` (chỉ người duyệt/Owner thấy) | `orange` | `ShieldAlert` | **Đáng ngờ** |
| Hạn chế đăng ký (no-show) | `rose` banner | `Ban` | **Bị hạn chế đến {ngày}** |

**Quy tắc bất khả xâm phạm:** `Pending`, `Chờ đồng bộ`, `Danh sách chờ` **không được** dùng màu xanh lá/biểu tượng ✓ (dành riêng cho kết quả đã được xác nhận). Mọi trạng thái = **nhãn chữ + biểu tượng + màu** (không chỉ màu — `NFR-QUAL-006`).

### 2.4 Màu phản hồi

| Loại | Dùng |
|---|---|
| Thành công | `emerald` (Toast, badge kết quả đã xác nhận) |
| Lỗi | `red-50/200/800` (`ErrorBanner`), viền field `red-400` |
| Cảnh báo (SLA, sắp hết hạn) | `amber` |
| Thông tin | `blue`/`sky` |

---

## 3. Typography

| Mục | Quy định |
|---|---|
| **Font** | **Inter** (400/500/600/700) — `index.html` đã preload Google Fonts, `--font-sans` đã khai báo; fallback `system-ui, -apple-system, 'Segoe UI', Roboto…`. 🔲 Kiểm tra Inter hiển thị đủ **dấu tiếng Việt**; cân nhắc **tự host** font (tránh phụ thuộc mạng ngoài trong hội trường) `[Assumption]`. |
| **Thang cỡ chữ** | Nhãn nhóm menu `11px uppercase tracking-wider semibold muted` · Chữ phụ/badge `12px` · Thân/field/nút `14px` (`text-sm`) · Tiêu đề thẻ `16px semibold` · Tiêu đề trang `20–24px semibold` · Mã QR/đếm ngược/đếm lượt `24–48px semibold` (số dạng tabular: `tabular-nums`) |
| **Trọng số** | 400 thân · 500 nhãn/nút · 600 tiêu đề/nhấn · 700 số liệu lớn |
| **Chiều cao dòng** | Thân `1.5`, tiêu đề `1.25` |
| **Ngôn ngữ** | `<html lang="vi">`; giữ nguyên dấu; không cắt chữ giữa từ; tên người/lớp dùng `truncate` + `title` |
| **Số & ngày** | `dd/MM/yyyy HH:mm` giờ Việt Nam (`src/lib/time.ts`); số có phân tách nghìn kiểu VN |

---

## 4. Bố cục & lưới

| Mục | Quy tắc |
|---|---|
| **Shell** | Sidebar trái + vùng nội dung. Sidebar: thẻ vai trò (icon + "Không gian …" + MSSV/tên) → nhóm menu có nhãn. ✅ `Layout.tsx`. |
| **Breakpoint** | Mobile `< 640px` (sidebar → **drawer**, đóng bằng `Esc`/chạm ngoài, có nút **Đăng xuất**) · Tablet `640–1023` · Desktop `≥ 1024` (sidebar có thể thu gọn — đã có `PanelLeft`). |
| **Lưới danh sách sự kiện** | `grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-6` ✅. |
| **Khoảng cách** | Thang 4px (`gap-1.5/2/3/4/6`); padding thẻ `p-4/p-6`; padding form field `px-3.5 py-2`. |
| **Độ rộng nội dung** | Trang đọc/form tối đa ~ `max-w-3xl`; bảng quản trị full-width trong container. |
| **Bo góc / bóng** | Thẻ & panel `rounded-2xl`; nút/field `rounded-lg` hoặc `rounded-xl`; badge `rounded-full`; bóng `shadow-xs` → hover `shadow-md`; modal/toast `shadow-lg`. |
| **Z-index** | Drawer < Modal/ConfirmDialog < Toast (`z-50`). |
| **Cố định** | Thanh trạng thái offline (S3) và nút hành động chính trên mobile nên **dính đáy** (`sticky bottom-0`) để dễ chạm bằng ngón cái. |
| **Tuyệt đối** | **320 CSS px** không mất nội dung chức năng, **không** cuộn ngang trừ bảng/sơ đồ lớn (có vùng cuộn riêng) — `NFR-QUAL-006`. *(Test evidence `TC-4.6-13` từng ghi nhận crash History ở 320px — xác nhận đã sửa.)* |

---

## 5. Thư viện thành phần (Component Style)

### 5.1 Đã có (`src/components/`) và điều chỉnh cần làm

| Component | Hiện trạng (đọc từ code) | Cần chỉnh/bổ sung |
|---|---|---|
| **Button** | 5 biến thể `primary/secondary/danger/outline/ghost`, 3 cỡ `sm(32)/md(40)/lg(48)`, `loading` (spinner `Loader2`), `icon`, focus ring | ⚠️ **Lệch token:** `primary` dùng `bg-blue-600` (Tailwind) thay vì `--qnu-primary #0789B7`; `Field` focus dùng `blue-500`. ➜ **Thống nhất** về token thương hiệu (định nghĩa `@theme` Tailwind 4 cho `--color-qnu-*` thay vì hex rải rác `bg-[#0789B7]`). Vùng chạm **tối thiểu 44×44px** trên mobile (đổi `sm` ở mobile hoặc dùng `md` mặc định). |
| **Field** | Nhãn `htmlFor`, dấu `*` bắt buộc, `aria-invalid`, `aria-describedby` (lỗi/gợi ý), lỗi `red` kèm biểu tượng ⚠ | Chỉ hỗ trợ `<input>`; **bổ sung** `TextArea`, `Select`, `DateTimePicker`, `FileInput`, `Checkbox`, đếm ký tự (lý do hủy 10–500, reject 255). `id` đang sinh `Math.random()` khi thiếu → dùng `useId()`. |
| **StatusBadge** | Xem §2.2 | Thêm các trạng thái §2.3. |
| **ErrorBanner** | `role="alert"`, icon, `message`, `code` (mã lỗi), nút đóng | Thêm tùy chọn nút **Thử lại**; hiển thị `traceId` rút gọn ở lỗi 5xx. |
| **EmptyState** | Khung nét đứt, icon tròn, tiêu đề, mô tả, `action` | OK; dùng nhất quán cho mọi danh sách. |
| **Toast** | Góc phải-dưới, 3 loại success/error/info, đóng được | Thêm `aria-live="polite"`; không dùng cho lỗi cần hành động (dùng `ErrorBanner`). |
| **ConfirmDialog** | Có (dùng cho đăng xuất) | Chuẩn hóa: tiêu đề hành động + **đối tượng** + **hậu quả**; focus mặc định ở nút *Hủy*; có biến thể *nhập lý do* (hủy sự kiện, từ chối). |

### 5.2 Thành phần mới cần dựng (🔲)

| Component | Dùng ở | Yêu cầu chính |
|---|---|---|
| `DataTable` (sắp xếp, phân trang, lọc, hàng rỗng, hàng tải) | Admin, BCS, Owner, Audit | Trên mobile chuyển thành **danh sách thẻ**; tiêu đề cột `scope="col"`; không chỉ dựa vào màu |
| `QrScanner` (bọc `html5-qrcode`) | Điểm danh QR | Xin quyền camera có giải thích; nút **Dừng quét**; chuyển camera trước/sau; xử lý từ chối quyền |
| `QrDisplay` (bọc `qrcode.react`) | `/events/:id/qr` | Mã lớn, vòng/thanh đếm ngược 10s, hiển thị `serverTime` sai lệch, cảnh báo mất kết nối |
| `AttemptCounter` | Điểm danh | `Lượt gửi xác nhận: n/3` + chấm tròn; dùng `details.attemptCount/maxAttempts` |
| `GeoPermissionPrompt` | Điểm danh GPS | Mục đích, ai xem, thời hạn lưu **trước** khi xin quyền (`NFR-SEC-011`) |
| `ImageUploader` | Evidence/Proxy | Xem trước ảnh, kiểm JPEG/PNG & < 5 MB, nén ảnh phía client là tùy chọn `[Assumption]` |
| `QuotaMeter` / `PoolEditor` | Form sự kiện, dashboard | Thanh used/capacity theo pool; lỗi gắn đúng dòng |
| `CalendarView` (Tuần/Tháng) | `/calendar` | Điều hướng bàn phím; nhãn trạng thái; mobile dạng danh sách theo ngày |
| `Stepper`/`Section` | Form sự kiện | Lưu nháp từng bước |
| `Timeline` | Khiếu nại, audit | Vòng 1 → vòng 2, quyết định, người, thời điểm |
| `OfflineQueueBar` | Shell (S3) | "Có n mục chờ đồng bộ" + *Đồng bộ ngay* |
| `RoleSwitcher` | Shell | Người nhiều vai trò `[Assumption AS-04]` |
| `ImportReport` | Admin import | Tổng/tạo/cập nhật/không đổi/lỗi + bảng lỗi từng dòng + tải báo cáo |
| `CountdownBadge` | Hạn khiếu nại, hạn Evidence | "Còn 2 ngày 3 giờ"; màu `amber` khi gần hạn |

### 5.3 Phong cách nút & thẻ

- **Nút chính (1 / vùng):** `primary`, chữ trắng, `rounded-lg`, `shadow-sm`. **Nguy hiểm:** `danger` + luôn qua `ConfirmDialog`. **Phụ:** `outline`. **Thứ yếu/inline:** `ghost`.
- **Nút disabled** phải **giải thích lý do** ngay cạnh (vd. "Đã quá hạn hủy") — không để nút xám câm.
- **Thẻ sự kiện:** `bg-white rounded-2xl border border-slate-200 shadow-xs hover:shadow-md`; thứ tự: badge trạng thái → tên → thời gian/địa điểm → `QuotaMeter` → nút/điều hướng.
- **Banner trạng thái cá nhân** đặt đầu trang chi tiết sự kiện (Đã đăng ký / Chờ #n / Bị hạn chế / Sự kiện đã hủy).

---

## 6. Mẫu màn hình chính (hướng dẫn bố cục)

### 6.1 Danh sách sự kiện (SV) ✅
Thanh công cụ (ô tìm kiếm có icon, bộ lọc loại hoạt động) trong thẻ trắng → lưới thẻ → phân trang. Mỗi thẻ: badge trạng thái đăng ký của tôi, tên, giờ, địa điểm, `Còn N suất`. Rỗng: `EmptyState` "Không có sự kiện phù hợp" + *Xóa bộ lọc*.

### 6.2 Chi tiết sự kiện (SV)
Cột chính: thông tin, audience, điều kiện, hạn. Cột phụ (mobile: **dưới đầu trang, dính đáy khi cần**): **khối hành động** theo trạng thái (Đăng ký/Hủy/Chờ #n → Điểm danh). Thứ tự ưu tiên thị giác: *trạng thái của tôi* → *hành động hiện tại* → *chi tiết*.

### 6.3 Điểm danh (khối thao tác trên mobile)
Một nút chính lớn (`lg`, full-width): **Quét mã QR** / **Điểm danh bằng vị trí** / **Nộp ảnh minh chứng**. Sau khi bấm: khung camera/đo vị trí chiếm màn, nút **Dừng** luôn thấy, `AttemptCounter` bên dưới. Kết quả: biểu tượng lớn + một câu + hành động tiếp theo.

### 6.4 Màn QR cho máy chiếu (`/events/:id/qr`) ✅
Nền sáng tương phản cao, **mã QR chiếm ≥ 60% chiều thấp màn hình**, đếm ngược lớn, tên sự kiện + cửa sổ điểm danh, không thanh điều hướng (đã nằm ngoài `Layout`).

### 6.5 Form sự kiện (Owner)
Chia section có tiêu đề; thanh hành động dính đáy: **Lưu nháp · Xem trước · Xuất bản**. Lỗi tổng hợp đầu form + lỗi từng field. Bảng **pools** có hàng thêm/xóa, tổng `Σ capacity / quota_total` hiển thị trực tiếp (đỏ khi vượt).

### 6.6 Dashboard Owner (S2)
Hàng thẻ số liệu: Đã đăng ký / Danh sách chờ / Đã điểm danh / Chờ duyệt (so với quota) · Biểu đồ quota theo pool (thanh ngang) · Điều khiển cổng (công tắc có xác nhận) · Bảng đăng ký. **Không** dùng biểu đồ trang trí; mỗi số liệu phải đối chiếu được với dữ liệu server.

### 6.7 Màn duyệt (BCS/CVHT/Owner)
Bố cục 2 cột (desktop): trái = **ảnh/hồ sơ** (zoom được), phải = thông tin SV, sự kiện, thời điểm nộp, nhãn Proxy, lịch sử, **hạn còn lại**, ô lý do + nút **Chấp nhận / Từ chối** cố định. Mobile: xếp dọc, nút dính đáy.

### 6.8 Quản trị (Admin)
Bảng dữ liệu + bộ lọc; thao tác nguy hiểm (khóa, thu hồi, bật `allowClassTransfer`) bằng `ConfirmDialog` nhập lý do. Import: vùng kéo-thả + tệp mẫu + `ImportReport`.

---

## 7. Hành vi Mobile / Desktop

| Chủ đề | Mobile (sinh viên chủ yếu) | Desktop (Owner/Admin chủ yếu) |
|---|---|---|
| Điều hướng | Drawer + (cân nhắc) thanh tab đáy 3–4 mục: Sự kiện · Lịch · Lịch sử · Tôi `[Assumption]` | Sidebar cố định, thu gọn được |
| Bảng dữ liệu | Thẻ xếp dọc, hành động trong menu `…` | Bảng đầy đủ cột, sắp xếp, lọc |
| Form dài | Một cột; nhóm theo section; hành động dính đáy | Hai cột khi hợp lý |
| Camera/GPS | Toàn màn hình, thao tác một tay | Dự phòng nhập tay/nộp ảnh |
| Chạm | Mục tiêu ≥ 44×44 px, khoảng cách giữa nút ≥ 8px | Hover/focus rõ |
| Mạng yếu | Skeleton, thử lại, hàng đợi offline, **không** mất dữ liệu đã nhập form khi lỗi | — |
| Ngang/dọc | Hỗ trợ cả hai; màn QR/Camera không khóa hướng | — |

**Ma trận trình duyệt** (`NFR-QUAL-007`): Chrome, Edge, Firefox, Safari — hai phiên bản ổn định gần nhất lúc nghiệm thu; ma trận thiết bị cụ thể (camera, GPS, quyền tệp, offline) **chưa chốt** (`TBD-NFR-04`) — không suy diễn.

---

## 8. Trải nghiệm theo luồng quan trọng (UX copy & hành vi)

| Tình huống | Thông điệp / hành vi bắt buộc |
|---|---|
| Đăng ký thành công | "Đăng ký thành công — bạn đã có suất chính thức." |
| Vào danh sách chờ | "Bạn đang ở vị trí **#n** trong danh sách chờ. **Bạn chưa có suất chính thức.** Hệ thống sẽ tự thông báo khi có suất." |
| Được đôn | "Tin vui! Bạn đã có suất chính thức cho {sự kiện}." |
| Quá hạn hủy | "Đã quá hạn hủy đăng ký (phải hủy trước giờ bắt đầu 12 giờ)." |
| Điểm danh thành công | Biểu tượng ✓ lớn + "Đã điểm danh lúc hh:mm" (**chỉ** sau khi server `ACCEPTED`) |
| QR hết hạn | "Mã đã hết hạn. Hãy quét lại mã đang hiển thị trên màn hình." + `n/3` |
| Hết 3 lượt | "Bạn đã dùng hết 3 lượt thử." + nút **Nộp ảnh minh chứng** + "Liên hệ Ban tổ chức" |
| Nộp Evidence xong | "Đã nộp. **Đang chờ Ban cán sự duyệt**" (màu amber, **không** ✓ xanh) |
| Lưu offline xong | "Đã lưu trên máy — **chờ đồng bộ**. Hệ thống sẽ gửi khi có mạng." |
| Lưu offline thất bại | "**Chưa lưu được** dữ liệu trên thiết bị. Hãy thử lại khi có mạng." (không hiện "Chờ đồng bộ") |
| Hủy sự kiện (Owner) | Hộp thoại: "Hủy **{tên}**? Sẽ thông báo tới **N** sinh viên. Không thể hoàn tác." + ô lý do (đếm 10–500) |
| Quyền riêng tư (GPS/ảnh) | Hộp thông tin ngắn trước khi gửi: *vì sao*, *ai xem được*, *giữ bao lâu* |

---

## 9. Khả năng tiếp cận (Accessibility — bắt buộc, `NFR-QUAL-006`)

| # | Yêu cầu | Kiểm tra |
|---|---|---|
| A-1 | Trạng thái không truyền đạt chỉ bằng màu (nhãn + icon) | Xem ở thang xám (đã có test `TC-4.3-19` grayscale) |
| A-2 | Mọi input có `<label>`; lỗi gắn `aria-describedby`; `aria-invalid` | Test component |
| A-3 | Toàn bộ luồng cốt lõi dùng được bằng **bàn phím**; **focus ring luôn thấy**; thứ tự Tab hợp lý; drawer/modal **bẫy focus** & `Esc` đóng | Kiểm thủ công + Playwright |
| A-4 | Viewport **320 px** không mất chức năng | Playwright viewport 320 |
| A-5 | Tương phản chữ ≥ 4.5:1 (thường), ≥ 3:1 (lớn/UI) | Đo công cụ; xử lý `--qnu-muted`, chữ trắng trên `#0789B7` |
| A-6 | `ErrorBanner` `role="alert"`; Toast `aria-live`; trạng thái tải `aria-busy` | — |
| A-7 | Ảnh có `alt`; icon trang trí `aria-hidden` (đã áp dụng) | — |
| A-8 | Đích chạm ≥ 44px trên mobile; không phụ thuộc hover | — |
| A-9 | Tôn trọng `prefers-reduced-motion` (đếm ngược QR, skeleton) | — |
| A-10 | Cho phép **dừng** quét QR/gửi vị trí và quay lại (`NFR-SAFE-007`) | — |

Chuẩn WCAG chính thức nếu áp dụng chưa chốt (`TBD-NFR-04`) — brief dùng **WCAG 2.1 AA làm mục tiêu thực hành** `[Assumption]`.

---

## 10. Khoảng trống giữa Figma, code và SRS (cần người phụ trách UI xử lý)

Đã ghi nhận trong repo (không phải phát hiện mới), kèm điểm lệch quan sát từ code:

| # | Khoảng trống | Hành động |
|---|---|---|
| G-1 | Figma `01 · login` thiếu: nút **Google SSO**, **Quên mật khẩu?**, màn **Đổi mật khẩu bắt buộc**, màn **Logout/Session timeout** | Bổ sung frame (S3) |
| G-2 | Figma thiếu **chuyển vai trò** cho user nhiều role; nhãn vai trò FE thiếu **Cố vấn học tập** | Thêm frame + `ROLE_LABELS.CVHT` |
| G-3 | Nav Figma có `Hồ sơ của tôi`, `Xuất dữ liệu`, `Cấu hình hệ thống` nhưng **chưa có frame chi tiết** *(MVP đọc cấu hình qua env/`application.yml`, chưa dựng `system_settings` DB)* | Thiết kế (`Cấu hình hệ thống` để Phase sau) |
| G-4 | Cụm CRUD **Khoa/Ngành/Lớp/Học kỳ + Import SV** đang nằm nhánh `ADMIN/EVENT OWNER` trong Figma — phải chuyển sang **SYSTEM_ADMIN** (`D-3`) | Di chuyển trong Figma |
| G-5 | Ghi chú GPS **60 m** trong Figma chỉ là ví dụ; mặc định hệ thống **50 m** (10–500) | Sửa ghi chú |
| G-6 | Nút Đăng xuất trên **mobile nav < 640px** chưa có trong Figma | Bổ sung |
| G-7 | **Chưa có thiết kế** cho: Waiting List, hủy/rút khỏi hàng chờ, GPS, Evidence/Proxy, hàng đợi offline, duyệt Evidence, khiếu nại 2 vòng, lịch, dashboard Owner, audit, import report, export | Thiết kế mới theo §5.2/§6 |
| G-8 | **Lệch token trong code:** `Button` primary `blue-600`, `Field` focus `blue-500`, ô tìm kiếm focus `blue-500` ≠ `#0789B7` | Hợp nhất token (§5.1) |
| G-9 | Hex thương hiệu viết cứng trong `className` (`bg-[#E5F4FC]`, `text-[#0789B7]`…) | Chuyển sang `@theme` Tailwind 4 |

> Các hạng mục G-1…G-7 cần **người phụ trách UI** cập nhật; agent **không** được tự bịa thiết kế trong Figma — báo người phụ trách UI (`R12`).

---

## 11. Tài sản & tiêu chí hoàn thành UI (Definition of Done cho mỗi màn)

- [ ] Đủ 4 trạng thái: **loading / empty / error / success** (`03 App Flow` §10).
- [ ] Mọi nhãn trạng thái dùng `StatusBadge` + token; không màu đơn thuần.
- [ ] Đạt A-1…A-10 (§9); viewport 320 px không lỗi.
- [ ] Chữ tiếng Việt có dấu, không văn bản cứng lẫn Anh–Việt; chuỗi hiển thị **tách khỏi luật nghiệp vụ** (`OTH-I18N-001`) — gom vào một nơi (vd. `src/lib/messages.ts`) `[Assumption]`.
- [ ] Hành động nguy hiểm qua `ConfirmDialog`; nút disabled có lý do.
- [ ] Không hiển thị "thành công" trước phản hồi server; không dùng dữ liệu quota cũ để xác nhận.
- [ ] Có test Vitest cho component/logic và Playwright cho luồng chính; `npm run lint && npm run test && npm run build` xanh (`R5`).
