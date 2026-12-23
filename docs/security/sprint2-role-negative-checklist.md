# Checklist kiểm thử phủ định 5 vai trò — Sprint 2 (QE-165)

> Story: QE-49 (NFR-SEC). Đi kèm bản rà DTO/header/PII [`sprint2-dto-pii-review.md`](sprint2-dto-pii-review.md) (QE-164).
> Phạm vi: mọi endpoint REST trên `develop` sau khi merge BE #81, #82, #84, #85, #91, #94; thêm tra cứu nhật ký kiểm toán (QE-207); thêm lịch sự kiện theo vai trò (QE-105); thêm đồng bộ điểm danh ngoại tuyến (QE-33); thêm danh sách người tham gia của chủ sự kiện (QE-75); thêm tra cứu chế tài hiện hành của sinh viên (`QE-14` / `GET /me/restrictions`); thêm quản trị tài khoản của SYSTEM_ADMIN (QE-35); thêm xuất báo cáo điểm danh (QE-63); thêm đổi/kích hoạt mật khẩu, phát liên kết của admin và danh sách đơn vị (QE-73).

## 1. Cách đọc và chạy

Checklist có hai tầng:

1. **Tầng vai trò (401/403)**, bảng §2. Kiểm tự động bằng `security/RoleMatrixTest` (unit, không cần DB) trên `SecurityConfiguration` thật:
   - mỗi endpoint × 6 trạng thái (khách + 5 vai trò), tổng 474 ca (79 endpoint);
   - đường dẫn hoặc method không khai báo: khách 401, mọi vai trò 403 (`denyAll`);
   - `matrixCoversEveryRegisteredEndpoint`: tập endpoint trong ma trận phải trùng khớp tập endpoint thật của các `@RestController`. Thêm endpoint mà không thêm dòng vào ma trận (hoặc ngược lại) thì test fail.
2. **Tầng phạm vi dữ liệu (404/403)**, bảng §3. Đúng vai trò nhưng sai chủ sở hữu, sai lớp hoặc sai người. Kiểm trong IT của từng module; ca chưa có test được bổ sung ở `security/DataScopeNegativeIT`.

Ký hiệu ở §2:
- ✅: tầng vai trò cho đi qua. Kết quả cuối còn phụ thuộc kiểm phạm vi và nghiệp vụ ở service (§3).
- 401: chưa đăng nhập. 403: sai vai trò.

Mỗi vai trò được kiểm riêng lẻ. Tài khoản thật có thể kiêm nhiều vai trò (BCS luôn có cả `STUDENT` và `CLASS_REPRESENTATIVE`; một người có thể kiêm `CVHT` và `EVENT_OWNER`); khi đó quyền là hợp của các cột tương ứng.

Lệnh chạy:

```bash
./mvnw -B -ntp test -Dtest='RoleMatrixTest'                     # tầng vai trò, không cần DB
./mvnw -B -ntp verify -Pintegration                             # toàn bộ, gồm IT ở §3 (cần PostgreSQL 17)
```

## 2. Ma trận vai trò (401/403)

Đường dẫn bỏ tiền tố `/api/v1`. Bảng sinh từ `RoleMatrixTest.MATRIX`; sửa ma trận thì cập nhật bảng.

| Endpoint | Khách | SV | BCS | Owner | CVHT | Admin |
|---|---|---|---|---|---|---|
| `POST /auth/login` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| `POST /auth/google` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| `POST /auth/refresh` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| `POST /auth/logout` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| `POST /auth/logout-all` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| `GET /auth/me` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| `POST /auth/change-password` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| `POST /auth/forgot-password` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| `POST /auth/reset-password` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| `POST /auth/activate` | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| `GET /me/notifications` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| `PATCH /me/notifications/{id}/read` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| `PATCH /me/notifications/read-all` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| `GET /activity-categories` | 401 | ✅ | ✅ | ✅ | ✅ | ✅ |
| `GET /events` | 401 | ✅ | 403 | ✅ | 403 | 403 |
| `GET /events/calendar` | 401 | ✅ | 403 | ✅ | ✅ | 403 |
| `GET /events/{id}` | 401 | ✅ | 403 | ✅ | 403 | 403 |
| `POST /events` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `PUT /events/{id}` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `GET /events/{id}/preview` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `POST /events/{id}/publish` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `PATCH /events/{id}/state` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `POST /events/{id}/cancel` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `DELETE /events/{id}` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `GET /events/{id}/qr` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `GET /events/{id}/participants` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `GET /events/{id}/export` | 401 | 403 | 403 | ✅ | 403 | ✅ |
| `GET /admin/exports/events` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /exports/departments` | 401 | 403 | 403 | ✅ | 403 | ✅ |
| `GET /classes` | 401 | 403 | 403 | ✅ | 403 | ✅ |
| `GET /admin/class-assignments` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/class-assignments/bcs` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/class-assignments/advisor` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `DELETE /admin/class-assignments/bcs/{id}` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `DELETE /admin/class-assignments/advisor/{id}` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/users` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/users/{id}` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/users/{id}/grant-role` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/users/{id}/revoke-role` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/users/{id}/lock` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/users/{id}/unlock` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/users/{id}/activation-link` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/users/{id}/reset-link` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/departments` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/imports/students` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/imports/students/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/imports/departments` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/imports/departments/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/imports/specializations` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/imports/specializations/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/imports/intake-programs` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/imports/intake-programs/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /admin/imports/classes` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/imports/classes/template` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/audit-logs` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `GET /admin/audit-logs/actions` | 401 | 403 | 403 | 403 | 403 | ✅ |
| `POST /events/{id}/registrations` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `GET /events/{id}/registrations/me` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `DELETE /events/{id}/registrations/me` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `POST /events/{id}/attendance/qr` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `POST /events/{id}/attendance/gps` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `POST /events/{id}/attendance/evidence` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `POST /events/{id}/attendance/proxy` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `POST /events/{id}/attendance/offline-sync` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `GET /events/{id}/attendance/me` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `GET /me/history` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `GET /review/evidences` | 401 | 403 | ✅ | 403 | 403 | 403 |
| `POST /review/evidences/{id}/approve` | 401 | 403 | ✅ | 403 | 403 | 403 |
| `POST /review/evidences/{id}/reject` | 401 | 403 | ✅ | 403 | 403 | 403 |
| `GET /review/evidences/{id}/file` | 401 | ✅ | ✅ | ✅ | ✅ | 403 |
| `POST /events/{id}/appeals` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `POST /appeals/{id}/escalate` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `GET /me/appeals` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `GET /advisor/appeals` | 401 | 403 | 403 | 403 | ✅ | 403 |
| `POST /advisor/appeals/{id}/decide` | 401 | 403 | 403 | 403 | ✅ | 403 |
| `GET /owner/appeals` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `POST /owner/appeals/{id}/decide` | 401 | 403 | 403 | ✅ | 403 | 403 |
| `GET /me/restrictions` | 401 | ✅ | 403 | 403 | 403 | 403 |
| `POST /restrictions/{id}/lift` | 401 | 403 | 403 | ✅ | 403 | 403 |

## 3. Phạm vi dữ liệu (đúng vai trò, sai đối tượng)

| # | Ca phủ định | Kết quả mong đợi | Test |
|---|---|---|---|
| S-01 | SV xem sự kiện không dành cho lớp mình, sự kiện DRAFT hoặc đã hủy | 404 | `EventIT` 9, `studentCannotSeeDraftEvent`, 19; `EventCancelIT.cancelledEventIsHiddenFromStudentsAndKeepsHistory` |
| S-02 | Owner B sửa, xem trước hoặc công bố sự kiện của Owner A | 403 | `EventIT` 8, `ownerBCannotPreviewOrPublishOwnerAEvent` |
| S-03 | Owner B đổi trạng thái hoặc hủy sự kiện của Owner A | 403 | `EventStateIT.stateChangesRequireOwnerPublishedEventAndKnownAction`, `EventCancelIT.cancelRequiresOwnerAndPublishedEvent` |
| S-03b | Owner B xóa bản nháp của Owner A | 403, sự kiện giữ nguyên | `EventDeleteIT.otherOwnerCannotDeleteDraft` |
| S-04 | Owner B lấy QR động của sự kiện Owner A | 403, không trả token | `DataScopeNegativeIT.otherOwnerCannotGetQrToken` (mới) |
| S-05 | SV đăng ký sự kiện không dành cho lớp mình | 403 | `RegistrationIT.wrongClassStudentCannotRegister` |
| S-06 | SV xem đăng ký của mình ở sự kiện chưa đăng ký | 404 | `RegistrationIT.getMyRegistrationSuccessAndNotFound` |
| S-06b | SV hủy đăng ký khi không có đăng ký (cùng lớp hoặc khác lớp); đăng ký của SV khác giữ nguyên | 404 | `DataScopeNegativeIT.studentCannotCancelRegistrationTheyDoNotHave` (mới) |
| S-07 | SV điểm danh (QR/GPS) khi chưa đăng ký | 403 | `AttendanceIT.checkInWithoutRegistrationFails`, `GpsAttendanceIT` 8 |
| S-08 | SV lớp khác gọi `attendance/me` của sự kiện không dành cho lớp mình | 404 | `DataScopeNegativeIT.studentOutsideAudienceGetsNotFoundForMyAttendance` (mới) |
| S-09 | Nộp hộ: tự nộp hộ chính mình, người nộp chưa đăng ký, SV đích ngoài phạm vi | 403 / 404 | `ProxyAttendanceIT.rejectsSelfProxyUnregisteredSubmitterOutOfScopeTargetAndReason` |
| S-10 | BCS duyệt hoặc từ chối minh chứng lớp khác, hoặc sau khi bị thu hồi phân công | 403, không đổi DB | `EvidenceReviewIT.outOfClassOrRevokedBcsReceives403` |
| S-11 | Xem file minh chứng: SV khác, người nộp hộ, Owner không sở hữu sự kiện, BCS sai lớp/đã thu hồi, CVHT không có đơn hoặc sai lớp, file đã dọn | 404 (như id không tồn tại) | `EvidenceFileIT` 7–11, 13 |
| S-12 | SV xem lịch sử: chỉ thấy dữ liệu của mình | Không có dòng của SV khác | `HistoryIT.studentDataIsolation` |
| S-13 | SV nộp khiếu nại cho sự kiện không tồn tại, DRAFT, hoặc `attendanceId` không thuộc mình | 404 | `AppealIT` 12, `evidenceRejectedRules` |
| S-14 | SV phúc khảo đơn của SV khác | 404 | `AppealIT` 15 |
| S-15 | CVHT xử lý đơn lớp không phụ trách hoặc đơn gán Owner; Owner xử lý đơn gán CVHT hoặc sự kiện khác | 404 | `AppealReviewIT` 7 |
| S-16 | Đánh dấu đã đọc thông báo của người khác | 404 | `NotificationIT.studentReadsMarksOneAndMarksAllWithCrossUserIsolation` |
| S-17 | Admin thu hồi phân công không tồn tại, đã thu hồi, hoặc sai loại (BCS qua đường CVHT) | 404 | `ClassAssignmentIT.revokingTwiceReturns404`, `revokingUnknownAssignmentReturns404`, `bcsAssignmentCannotBeRevokedThroughAdvisorPath` |
| S-18 | Lịch sự kiện: SV thấy sự kiện `DRAFT`, của lớp khác, hoặc `CANCELLED` khi không còn dòng đăng ký; Owner thấy sự kiện của Owner khác; CVHT thấy sự kiện của lớp chưa phân công hoặc đã thu hồi phân công; gọi `as` với vai trò mình không có | Không có dòng ngoài phạm vi; `as` sai vai trò 403 | `EventCalendarIT.ownerSeesOwnEventsOfEveryStatusSortedByStart`, `studentSeesPublishedEventsOfOwnClassWithRegistrationStatus`, `studentSeesCancelledEventOnlyWhileStillRegistered`, `advisorSeesPublishedAndCancelledEventsOfAssignedClasses`, `revokedAdvisorAssignmentNoLongerGrantsAccess`, `perspectiveRequiresTheMatchingRole` |
| S-19 | Owner xem danh sách người tham gia của sự kiện thuộc Owner khác, hoặc của sự kiện không tồn tại | 404, không trả dòng nào | `EventParticipantsIT.eventOutsideOwnershipReturns404` |
| S-20 | SV B gọi `GET /me/restrictions` khi chỉ SV A có chế tài; hoặc gọi khi chế tài đã gỡ/hết hạn | `200 []`, không lộ chế tài của SV khác | `StudentMyRestrictionsIT.rbacEmptyListCrossStudentIsolationAndNoReadAudit`, `fullLifecycleTransitionsAndDeterministicOrdering` |
| S-21 | Admin quản trị tài khoản: tự khóa; tự gỡ `SYSTEM_ADMIN` của mình; hai admin gỡ vai trò của nhau cùng lúc; gỡ vai trò cuối cùng của tài khoản; cấp `EVENT_OWNER` thiếu hoặc sai `unitId`; thao tác trên tài khoản không tồn tại | 403 / 400 / 404, không đổi DB; bị từ chối vẫn ghi audit `DENIED` | `AdminUserIT.adminCannotLockOwnAccount`, `adminCannotRevokeOwnAdminRole`, `lastRoleCannotBeRevoked`, `grantingEventOwnerRequiresAnExistingUnit`, `unknownUserReturns404`; `AdminUserConcurrentRevocationIT.simultaneousMutualRevocationKeepsOneSystemAdmin` (mới) |
| S-22 | Owner xuất báo cáo sự kiện thuộc Owner khác hoặc không tồn tại; giữ nguyên quyền SYSTEM_ADMIN trên mọi sự kiện | 404 + ghi audit `EVENT_EXPORT_DENIED` khi sai Owner; 200 với Owner sở hữu và Admin | `EventAttendanceExportIT.enforcesRoleAndScopeAccessControlWithAuditTrail` |
| S-23 | Dùng lại token đã tiêu thụ; token hết hạn; token không tồn tại; token kích hoạt đưa vào endpoint đặt lại mật khẩu và ngược lại; đặt lại mật khẩu cho tài khoản bị khóa sau khi phát liên kết; dùng liên kết kích hoạt và liên kết đặt lại đã phát trước khi mật khẩu được đổi hoặc đặt lại; dùng liên kết kích hoạt khi tài khoản đã có mật khẩu; đổi mật khẩu thiếu hoặc sai mật khẩu hiện tại; phát liên kết kích hoạt cho tài khoản đã có mật khẩu hoặc đang khóa; SV và khách gọi endpoint phát liên kết; phát liên kết cho tài khoản không tồn tại | 400 / 403 / 404, không đổi mật khẩu, token không bị tiêu thụ, không gửi thư; token không tồn tại và token hết hạn trả cùng một phản hồi | `PasswordCredentialIT.resetPasswordRejectsReplayingAUsedToken`, `resetPasswordRejectsAnExpiredToken`, `tokenRedemptionGivesTheSameAnswerForUnknownAndExpiredTokens`, `activationAndResetTokensAreNotInterchangeable`, `resetPasswordIsRejectedForAnAccountLockedAfterTheLinkWasIssued`, `settingTheFirstPasswordInvalidatesLinksIssuedEarlier`, `changingThePasswordInvalidatesTheResetLinkIssuedEarlier`, `resettingThePasswordInvalidatesLinksIssuedEarlier`, `activationLinkIsRejectedOnceTheAccountHasAPassword`, `changeOwnPasswordRejectsWrongCurrentPasswordAndKeepsEverything`, `changeOwnPasswordRequiresCurrentPasswordOnceTheAccountHasAPassword`, `activationLinkIsRejectedWhenTheAccountAlreadyHasAPassword`, `adminLinksAreRejectedForALockedAccount`, `adminLinkEndpointsRejectNonAdminCallersAndUnknownUsers`; `AdminDepartmentIT.departmentListIsOnlyForSystemAdmin` (mới) |

## 4. Nhận xét

**403 và 404 cho dữ liệu ngoài phạm vi chưa thống nhất giữa các module.**
- Trả **404** (ẩn sự tồn tại): khiếu nại (S-13..15), file minh chứng (S-11), `attendance/me` (S-08), hủy đăng ký (S-06b), thông báo (S-16).
- Trả **403**: sự kiện của Owner khác (S-02..04, gồm xóa nháp S-03b), duyệt minh chứng lớp khác (S-10), đăng ký sai lớp (S-05).
- Id là UUID ngẫu nhiên nên khó dò, rủi ro thấp. Các trường hợp 403 hiện là hành vi đã chốt của từng module, checklist ghi nhận đúng hiện trạng.
- **Đề xuất:** nếu nhóm muốn thống nhất "ngoài phạm vi → 404" (giống A-EVD-01..04, A-REV-13..17), cần ghi quyết định mới vào `docs/decisions.md` và để chủ module (A1, A3) sửa cùng test.

## 5. Kiểm tra thủ công trước release

Chạy trên môi trường staging với tài khoản thật của từng vai trò. Mục đích là bắt cấu hình sai mà test dùng `SecurityConfiguration` không thấy, như proxy, CORS hay cookie `Secure`.

- [ ] Không token: `GET /api/v1/me/history` → 401, body `code = UNAUTHENTICATED`, không có stack trace.
- [ ] Token SV gọi một endpoint Admin (`GET /api/v1/admin/class-assignments`) → 403 `FORBIDDEN`.
- [ ] Token hết hạn → 401; FE tự làm mới phiên hoặc chuyển về trang đăng nhập.
- [ ] Mỗi vai trò mở các màn hình của mình trên FE; menu không hiện mục của vai trò khác.
- [ ] Lặp lại S-04, S-11 và S-15 bằng hai tài khoản khác nhau cùng vai trò.
- [ ] Ứng dụng đứng sau reverse proxy: gọi `POST /api/v1/auth/forgot-password` từ hai máy khác nhau, mỗi máy vài lần trong 15 phút (tổng dưới 20 mỗi máy) và nhận đủ thư. Nếu máy thứ hai không nhận thư thì ứng dụng đang thấy chung một địa chỉ IP của proxy, cần bật cấu hình forward-headers (`A-QE73-04`).
- [ ] Header phản hồi có `X-Content-Type-Options`, `X-Frame-Options`, `Cache-Control: no-store`, và `Strict-Transport-Security` trên HTTPS (QE-164).

## 6. Còn lại

- Đồng bộ kiểm tra phạm vi bổ sung nếu mở rộng xuất báo cáo theo lớp cho `CVHT` hoặc `CLASS_REPRESENTATIVE` ở các story sau (hiện `GET /events/{id}/export` chỉ mở cho `EVENT_OWNER` và `SYSTEM_ADMIN` theo hợp đồng `QE-63`).
