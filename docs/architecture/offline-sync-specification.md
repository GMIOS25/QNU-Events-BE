# Đặc tả Kiến trúc & Ma trận Kiểm thử Đồng bộ Ngoại tuyến Store-and-Forward 24h (`QE-33` / `QE-194` — Subsumed `QE-9`)

> **Jira:** `QE-33` (`[UC019] Hàng đợi Offline Store-and-Forward Client IndexedDB & Engine đồng bộ offline-sync`) · Subtasks: `QE-194` (Design/Subsumed `QE-9`), `QE-195` (BE Engine), `QE-196` (FE IndexedDB + `OfflineQueueBar` + auto-sync `<= 10s`).  
> **Downstream Stories:** `QE-76` (`OFFLINE_QR`), `QE-77` (`OFFLINE_GPS`), `QE-78` (`EVIDENCE` offline).  
> **Tham chiếu đóng băng:** [`decisions.md`](../decisions.md) (`D-6`, `A-04`, `A-05`, `A-QE8-01..07`, `A-QE33-01..08`), [`attendance-consistency-design.md`](attendance-consistency-design.md) §6.3, [`dynamic-qr-specification.md`](dynamic-qr-specification.md) §4, [`sprint2-contract.md`](../api/sprint2-contract.md) §5, [`error-codes.md`](../api/error-codes.md).

---

## 1. Mục tiêu & Ranh giới Bảo mật (`D-6`, `R9`, `NFR-SEC-010`)

1. **Cấm tuyệt đối Offline Prefetch (`D-6`):** Hệ thống không tải trước chuỗi mã QR động tương lai về thiết bị sinh viên. Ban tổ chức vẫn trình chiếu mã QR xoay vòng `10s` (grace `3s`); sinh viên chỉ lưu tại chỗ dữ liệu **thực sự đã quét/đo/chụp được lúc mất mạng**.
2. **Server là nguồn sự thật (`R9`):**
   - Máy chủ không tin `studentId`, `role`, hay đồng hồ client (`capturedAt`) làm bằng chứng duy nhất.
   - Với `OFFLINE_QR` (`QE-76` / `QE-197`): tính hợp lệ thời điểm quét được chứng minh bằng **chữ ký HMAC-SHA256 trên `epoch`** nằm chặt trong tập epoch phát hành hợp lệ `[floor(attendanceOpenAt / R), floor(attendanceCloseAt / R)]` và `epoch <= floor(serverNow / R)` (không cho phép token trước giờ mở lọt qua nhờ grace period — `A-QE76-01`). Lùi đồng hồ thiết bị (`capturedAt`) không thể làm mã hết hạn/giả/tương lai được chấp nhận.
   - Với `OFFLINE_GPS` (`QE-77` / `QE-199` / `QE-200`): máy chủ kiểm tra toàn vẹn `payloadSha256` (gồm chuẩn hóa số âm gần `0` theo `A-QE77-01`), kiểm tra `capturedAt` nằm trong `[attendanceOpenAt, attendanceCloseAt]` và không vượt quá `serverNow + clockSkewSeconds` (`300s`), tính lại Haversine gốc không làm tròn sớm bằng tọa độ tâm sự kiện trên DB, lưu `method = 'OFFLINE_GPS'` + `is_offline_late_sync`, và áp dụng chính sách `suspicious_flag` (`accuracyMeters > 100.0 m`, ẩn hoàn toàn với SV; không ghi tọa độ thô vào `audit_logs`).
   - Với `EVIDENCE` (`QE-78` / `QE-201` / `QE-202`): nếu thiếu/rỗng part ảnh multipart trả `422 INVALID_EVIDENCE_FILE` (`counted = false`, `A-QE78-01`); máy chủ kiểm tra `payloadSha256`, magic bytes JPEG/PNG, kích thước `< 5 MB`, chiều ảnh chống decompression bomb (`EvidenceFileValidator`), lưu vào `EvidenceStoragePort` (private FS ngoài web root, tự dọn tệp mồ côi khi lỗi/rollback) và tạo bản ghi `status = PENDING` để Ban cán sự lớp duyệt qua `EvidenceReviewService` (không bao giờ báo `ACCEPTED`, không lộ `storageKey`).
3. **Giới hạn của Hash Toàn vẹn (`NFR-SEC-010`):** `payloadSha256` chỉ dùng để phát hiện lỗi lưu trữ/truyền tải hoặc chỉnh sửa thô trên IndexedDB/trên đường truyền; **không** phải bằng chứng mật mã tuyệt đối về vị trí vật lý hay thời gian thật của client GPS.
4. **Cửa sổ Đồng bộ 24 giờ (`OFFLINE_SYNC_MAX_WINDOW`) & Cờ hậu kiểm:**
   - Cấu hình `app.attendance.offline-sync-max-window-hours` (mặc định `24` giờ sau `attendance_close_at`, kết thúc trước job `NO_SHOW` `QE-14`).
   - Bản ghi `OFFLINE_QR` / `OFFLINE_GPS` đồng bộ sau `attendance_close_at + 24h` bị từ chối với **`422 OFFLINE_SYNC_WINDOW_EXPIRED`** (`counted = true`).
   - Bản ghi `EVIDENCE` đồng bộ theo `COALESCE(evidence_deadline, attendance_close_at + 24h)`; quá hạn trả `422 OFFLINE_SYNC_WINDOW_EXPIRED` với **`counted = false`** (`A-04`).
   - Mọi bản ghi hợp lệ nhận tại `serverNow > attendance_close_at` (trong cửa sổ cho phép) được gắn **`attendances.is_offline_late_sync = true`** để Ban tổ chức / hậu kiểm phân biệt.

---

## 2. Hợp đồng API & Chuẩn hóa `payloadSha256`

### 2.1 Endpoint duy nhất (`POST /api/v1/events/{id}/attendance/offline-sync`)

- **Quyền hạn:** Chỉ `ROLE_STUDENT` (`401 UNAUTHENTICATED` với khách, `403 FORBIDDEN` với vai trò khác).
- **Header bắt buộc:** `Idempotency-Key` (`1..100` ký tự) — lỗi trả `400 VALIDATION_FAILED`.
- **Hỗ trợ 2 `Content-Type`:**
  1. `application/json`: dành cho batch chỉ gồm `OFFLINE_QR` và/hoặc `OFFLINE_GPS`.
  2. `multipart/form-data`: dành cho batch có kèm ít nhất 1 mục `EVIDENCE`:
     - Part `payload`: chuỗi JSON của `OfflineSyncBatchRequest`.
     - Part ảnh: tên part khớp `item.fileRef` (mặc định `file_<clientAttemptId>`).
- **Giới hạn batch:** `1 <= items.size() <= 20` (`app.attendance.offline-sync-max-batch-size`); cấm trùng `clientAttemptId` trong cùng một request (`400 VALIDATION_FAILED`).

### 2.2 Quy tắc tính `payloadSha256` khớp 1-1 giữa FE và BE

| `method` | Chuỗi / byte chuẩn hóa trước khi băm `SHA-256` (64 ký tự hex chữ thường) |
|---|---|
| `OFFLINE_QR` | UTF-8 của `"OFFLINE_QR|" + eventId + "|" + token.trim()` |
| `OFFLINE_GPS` | UTF-8 của `"OFFLINE_GPS|" + eventId + "|" + lat.toFixed(6) + "|" + lng.toFixed(6) + "|" + accuracyMeters.toFixed(2) + "|" + capturedAtEpochMillis` *(chuẩn hóa `-0.0 -> 0.0`, locale `ROOT`)* |
| `EVIDENCE` | Toàn bộ byte gốc của tệp ảnh JPEG/PNG (`rawFileBytes`) |

### 2.3 Idempotency cấp từng mục (`attendance_attempts`)

- Mỗi mục dùng `clientAttemptId` (UUID v4 sinh lúc ghi nhận ngoại tuyến) làm `attendance_attempts.idempotency_key` theo `(event_id, student_id, clientAttemptId)` kết hợp `payload_hash = SHA-256("OFFLINE_SYNC|" + eventId + "|" + method + "|" + clientPayloadSha256 + "|" + serverCanonicalSha256 + "|" + capturedAtEpochMillis)`.
- Retry cùng batch hoặc gửi lại mục đã xử lý → trả nguyên kết quả đã lưu kèm `replayed: true`, không tạo điểm danh trùng và không tăng số lần thử.
- Tái sử dụng `clientAttemptId` với `method` hoặc dữ liệu khác → mục đó nhận `outcome: "REJECTED"`, `reasonCode: "VALIDATION_FAILED"`, `detailReason: "IDEMPOTENCY_PAYLOAD_MISMATCH"`, `httpStatus: 400`, không làm hỏng các mục hợp lệ khác trong batch.

---

## 3. Sơ đồ Tuần tự (Sequence Diagrams)

### 3.1 Lưu cục bộ khi mất mạng (Client IndexedDB — `ATT-020`)

```mermaid
sequenceDiagram
    autonumber
    actor Student as Sinh viên (Mất mạng)
    participant UI as AttendanceSlot / ImageUploader
    participant Hash as payloadHash.ts (SHA-256)
    participant IDB as IndexedDB (qnu_events_offline_queue)
    participant Bar as OfflineQueueBar (Shell)

    Student->>UI: Quét QR / Lấy GPS / Chọn ảnh minh chứng khi !navigator.onLine
    UI->>UI: Kiểm tra event.allowOfflineSync !== false và userId hợp lệ
    UI->>Hash: Tính payloadSha256 chuẩn hóa + sinh clientAttemptId (UUID v4)
    Hash-->>UI: { clientAttemptId, payloadSha256 }
    UI->>IDB: put(item { userId, eventId, state: "PENDING_SYNC", ... })
    alt tx.oncomplete thành công
        IDB-->>UI: Xác nhận đã ghi bền vững xuống đĩa
        IDB-->>Bar: notifyOfflineQueueChanged()
        UI-->>Student: Hiển thị "Đã lưu — Chờ đồng bộ"
        Bar-->>Student: Hiển thị "Có N mục chờ đồng bộ" + nút "Đồng bộ ngay"
    else IndexedDB lỗi / QuotaExceededError / bị chặn
        IDB-->>UI: OfflineQueueStorageError
        UI-->>Student: Báo lỗi "Chưa lưu được..." (KHÔNG báo "Chờ đồng bộ")
    end
```

### 3.2 Tự động đồng bộ khi có mạng trở lại (`<= 10s`) & Xác thực trên Server

```mermaid
sequenceDiagram
    autonumber
    participant Browser as Browser online event
    participant Bar as OfflineQueueBar (useOfflineQueue)
    participant Engine as offlineSyncEngine (per-user mutex)
    participant IDB as IndexedDB (scoped by userId)
    participant Ctrl as AttendanceController
    participant Svc as OfflineSyncService
    participant DB as PostgreSQL (advisory lock + TX)
    participant Audit as AuditService (post-commit)

    Browser->>Bar: window "online" (hoặc SV bấm "Đồng bộ ngay")
    Note over Bar: Auto-sync kích hoạt sau 1.5s (<= 10s, NFR-PERF-006)
    Bar->>Engine: syncOfflineQueueForUser(currentUserId)
    Engine->>IDB: getOfflineQueueItemsByUser(currentUserId)
    IDB-->>Engine: Danh sách PENDING_SYNC của riêng currentUserId (nhóm theo eventId)
    Engine->>IDB: Đánh dấu state = "SYNCING"
    Engine->>Ctrl: POST /api/v1/events/{id}/attendance/offline-sync (JSON hoặc Multipart + Idempotency-Key)
    Ctrl->>Svc: syncBatch(eventId, batchKey, request, files, traceId)

    loop Từng mục trong batch (tuần tự)
        Svc->>DB: Fast-path tìm attendance_attempts(eventId, studentId, clientAttemptId)
        alt Đã xử lý trước đó (Idempotent Replay)
            DB-->>Svc: AttendanceAttempt cũ (khớp method & payload_hash)
            Svc-->>Svc: Trả kết quả cũ (replayed = true), không tăng attempt
        else Mục mới
            Svc->>DB: BEGIN TX + pg_advisory_xact_lock(eventId:studentId)
            Svc->>DB: Re-check idempotency + kiểm tra PUBLISHED, allow_offline_sync, REGISTERED, ACCEPTED, 3-attempt, cửa sổ 24h, payloadSha256
            Svc->>Svc: Xác thực HMAC+epoch (QR) / Haversine+capturedAt (GPS) / EvidenceFileValidator (EVIDENCE)
            Svc->>DB: Lưu attendances (is_offline_late_sync) / attendance_evidences + attendance_attempts
            DB-->>Svc: COMMIT TX (giải phóng lock & connection)
            Svc->>Audit: record(ATTENDANCE_OFFLINE_SYNC_ACCEPT/REJECT) bọc try/catch
        end
    end

    Svc-->>Ctrl: 200 OK { results: [...] }
    Ctrl-->>Engine: OfflineSyncBatchResponse
    Engine->>IDB: Cập nhật từng mục -> SYNCED (ACCEPTED/PENDING) hoặc REJECTED (kèm reasonCode & message)
    Engine-->>Bar: Invalidate TanStack Query (my-attendance, history, event)
    Bar-->>Browser: Cập nhật trạng thái thật từ máy chủ (không báo thành công giả)
```

---

## 4. Thiết kế Lưu trữ Client (`IndexedDB`) & Cô lập Tài khoản

- **DB:** `qnu_events_offline_queue` (version `1`), object store `attendance_queue` (`keyPath: "clientAttemptId"`).
- **Chỉ mục:** `by_user` (`userId`) và `by_user_event` (`["userId", "eventId"]`).
- **Cô lập tài khoản (`userId`):** Mọi thao tác đọc/cập nhật/xóa/đồng bộ đều đối chiếu `item.userId === currentUserId`. Khi sinh viên A đăng xuất và sinh viên B đăng nhập trên cùng thiết bị:
  - Mục của A vẫn an toàn trong IndexedDB nhưng hoàn toàn ẩn với B và không bao giờ bị đồng bộ dưới JWT của B.
  - Khi A đăng nhập lại, hàng đợi của A tự xuất hiện và đồng bộ bình thường.
- **Bảo toàn khi hết phiên (`401`):** Nếu gặp HTTP `401` khi đang đồng bộ, engine dừng vòng lặp và giữ nguyên các mục chưa xử lý ở trạng thái `PENDING_SYNC` thay vì xóa hay đánh dấu `REJECTED`.

---

## 5. Ma trận Kiểm thử Bắt buộc (`QE-33` / `QE-194..196`)

| ID | Tầng | Kịch bản kiểm thử | Kết quả kỳ vọng | Bộ test thực thi |
|---|---|---|---|---|
| **OFF-01** | BE Unit | `QrTokenService.verifyForOfflineSync`: token ký trong `[open, close]` sync đúng giờ và sync muộn trong 24h | Hợp lệ (`isValid = true`) | `QrTokenServiceTest` |
| **OFF-02** | BE Unit | `QrTokenService.verifyForOfflineSync`: token epoch tương lai, trước giờ mở, sau giờ đóng, sai chữ ký, sai event, malformed | Từ chối đúng `QR_FROM_FUTURE` / `QR_EXPIRED` / `QR_BAD_SIGNATURE` / `QR_WRONG_EVENT` / `QR_MALFORMED` | `QrTokenServiceTest` |
| **OFF-03** | BE Unit/IT | `OFFLINE_QR` đồng bộ trong khung (`<= closeAt`) vs đồng bộ muộn (`closeAt < now <= closeAt + 24h`) | `ACCEPTED`, `isOfflineLateSync = false` (trong khung) / `true` (muộn), lưu DB `attendances.is_offline_late_sync` | `OfflineSyncServiceTest`, `OfflineSyncIT` |
| **OFF-04** | BE Unit/IT | Biên chính xác 24h (`closeAt + 24h`) vs quá hạn (`closeAt + 24h + 1s`) | Đúng 24h: `ACCEPTED`; quá 1s: `REJECTED` `OFFLINE_SYNC_WINDOW_EXPIRED` (`httpStatus = 422`, `counted = true`) | `OfflineSyncServiceTest`, `OfflineSyncIT` |
| **OFF-05** | BE Unit/IT | `OFFLINE_GPS` trong bán kính, ngoài bán kính, độ chính xác kém (`> 100m`), sửa `capturedAt` tương lai / ngoài khung | Trong bán kính → `ACCEPTED` (+ `suspicious_flag=true` ẩn với SV); ngoài bán kính → `GPS_OUT_OF_RANGE` (`counted=true`); sai `capturedAt` → `REJECTED` (`counted=true`) | `OfflineSyncServiceTest`, `OfflineSyncIT` |
| **OFF-06** | BE Unit/IT | `EVIDENCE` qua multipart `/attendance/offline-sync` (hợp lệ, sai magic bytes, quá hạn, dọn tệp rác khi lỗi) | Hợp lệ → `outcome = PENDING`, `attendanceStatus = PENDING`, không báo `ACCEPTED`; lỗi file → `INVALID_EVIDENCE_FILE` (`counted = false`), dọn tệp đã ghi | `OfflineSyncServiceTest`, `OfflineSyncIT`, `AttendanceControllerTest` |
| **OFF-07** | BE Unit/IT | Chỉnh sửa payload (`payloadSha256` lệch), tái sử dụng `clientAttemptId` sai payload, gửi lặp batch & gửi song song nhiều luồng | Lệch hash → `VALIDATION_FAILED` (`PAYLOAD_INTEGRITY_MISMATCH`); gửi lặp → `replayed = true`, 0 trùng lặp, 0 tăng lượt; song song → tối đa 1 `ACCEPTED`, 0 lỗi `500` | `OfflineSyncServiceTest`, `OfflineSyncIT` |
| **OFF-08** | BE Unit/IT | `events.allow_offline_sync = false`, chưa đăng ký, đã điểm danh, chạm trần 3 lượt (dùng chung online + offline) | `FORBIDDEN (OFFLINE_SYNC_DISABLED)` / `NOT_REGISTERED` / `ALREADY_CHECKED_IN` / `ATTEMPT_LIMIT_REACHED` (`counted = false`) | `OfflineSyncServiceTest`, `OfflineSyncIT` |
| **OFF-09** | BE Security | Phân quyền 5 vai trò + khách trên `POST /api/v1/events/{id}/attendance/offline-sync` | Khách `401`; `STUDENT` qua; `BCS`/`EVENT_OWNER`/`CVHT`/`SYSTEM_ADMIN` `403` | `SecurityConfigurationTest`, `RoleMatrixTest`, `OfflineSyncIT` |
| **OFF-10** | FE Unit | IndexedDB bền vững qua đóng/mở kết nối, cô lập tuyệt đối theo `userId` (đổi SV A → SV B), lỗi ghi đĩa (`QuotaExceededError`) | Giữ nguyên mục sau reopen; B không thấy mục của A; lỗi ghi báo `"chưa lưu"` (`ATT-020`), không hiện `"Chờ đồng bộ"` | `offlineQueueDb.test.ts` |
| **OFF-11** | FE Unit | `OfflineQueueBar` & engine: tự động đồng bộ `<= 10s` khi `online`, nút `"Đồng bộ ngay"`, chống chạy song song, hiển thị đúng `ACCEPTED` / `PENDING` / `REJECTED`, giữ nguyên khi `401`/lỗi mạng | Tự sync sau `1.5s` (`<= 10s`); `EVIDENCE` hiện `"Chờ BCS duyệt"`; mục bị từ chối hiện đúng lý do; vai trò ngoài `STUDENT` không thấy bar | `OfflineSyncEngine.test.tsx` |
