package SeleniumTest;

import SeleniumTest.config.BaseSeleniumTest;
import SeleniumTest.config.SeleniumConfig;
import SeleniumTest.config.SeleniumTestDataFactory;
import SeleniumTest.pages.EventDetailPage;
import SeleniumTest.pages.LoginPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Sprint 2 Selenium Full-Stack E2E: GPS Attendance via Chrome CDP Emulation (QE-55),
 * Evidence Photo Upload & Invalid File Guard + Secure Own Viewer (QE-42 / QE-162),
 * and Proxy Evidence Submission by Classmate (QE-19).
 */
@Tag("selenium")
@DisplayName("Sprint 2 Selenium UI - Điểm danh GPS, Ảnh Minh chứng & Điểm danh hộ (Proxy)")
class AttendanceSprint2SeleniumTest extends BaseSeleniumTest {

    @Test
    @DisplayName("S2-ATT-01: Điểm danh GPS qua CDP Geolocation — ngoài bán kính báo GPS_OUT_OF_RANGE (1/3), trong bán kính báo ACCEPTED kèm khoảng cách [QE-55]")
    void s2Att01_gpsOutOfRangeThenInsideRadiusAccepted() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo sinh viên tạm thời độc lập");
        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String studentLogin = "uigps_" + UUID.randomUUID().toString().substring(0, 8);
        UUID studentId = DB.createTemporaryUser(
                studentLogin, SeleniumConfig.demoPassword(), "SV GPS E2E",
                SeleniumTestDataFactory.uniqueStudentCode(),
                UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID), "STUDENT", "ACTIVE"
        );
        trackUserForCleanup(studentId);
        String studentToken = apiLogin(studentLogin);

        String eventId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.gpsActiveNowEventPayload(
                SeleniumTestDataFactory.uniqueTitle("GPS Attendance E2E"),
                30,
                List.of(SeleniumConfig.CLASS_K49CNTT1_ID),
                SeleniumTestDataFactory.QNU_VENUE_LAT,
                SeleniumTestDataFactory.QNU_VENUE_LNG,
                SeleniumTestDataFactory.DEFAULT_GPS_RADIUS_METERS
        ));
        apiRegisterStudent(studentToken, eventId);

        new LoginPage(driver, wait).loginAs(studentLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");

        // 1. Outside radius (~1.7 km away) -> 422 GPS_OUT_OF_RANGE, attempt counter 1/3
        setGeolocation(13.770000, 109.230000, 12.0);
        EventDetailPage detail = new EventDetailPage(driver, wait).open(eventId);
        assertTrue(detail.isGpsAttendancePanelVisible());
        assertTrue(detail.getAttemptCounterText().contains("0/3"));

        detail.clickGpsCheckInButton();
        String outBanner = detail.getErrorBannerText();
        assertTrue(outBanner.contains("vượt quá bán kính cho phép") || outBanner.contains("ngoài bán kính điểm danh"),
                "Phải thông báo lỗi ngoài bán kính GPS_OUT_OF_RANGE");
        wait.until(d -> detail.getAttemptCounterText().contains("1/3"));

        // 2. Inside radius (~6 m away) -> 200 ACCEPTED with verified distance
        detail.dismissErrorBanner();
        setGeolocation(SeleniumTestDataFactory.QNU_VENUE_LAT + 0.00005, SeleniumTestDataFactory.QNU_VENUE_LNG + 0.00002, 8.0);
        detail.clickGpsCheckInButton();
        detail.waitForCheckInSuccess();
        String distanceText = detail.getGpsAcceptedDistanceText();
        assertTrue(distanceText.contains("/ 60 m cho phép"), "Phải hiển thị khoảng cách xác thực / 60 m");
    }

    @Test
    @DisplayName("S2-ATT-02: Nộp ảnh minh chứng — chặn file giả magic bytes, nộp JPEG hợp lệ -> PENDING & xem lại qua SecureEvidenceImage [QE-42 / QE-162]")
    void s2Att02_evidenceInvalidFileGuardAndValidJpegPendingWithViewer() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo sinh viên tạm thời độc lập");
        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String studentLogin = "uiev_" + UUID.randomUUID().toString().substring(0, 8);
        UUID studentId = DB.createTemporaryUser(
                studentLogin, SeleniumConfig.demoPassword(), "SV Minh Chứng E2E",
                SeleniumTestDataFactory.uniqueStudentCode(),
                UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID), "STUDENT", "ACTIVE"
        );
        trackUserForCleanup(studentId);
        String studentToken = apiLogin(studentLogin);

        String eventId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.evidenceActiveNowEventPayload(
                SeleniumTestDataFactory.uniqueTitle("Evidence Primary E2E"),
                30,
                List.of(SeleniumConfig.CLASS_K49CNTT1_ID)
        ));
        apiRegisterStudent(studentToken, eventId);

        Path invalidFakeJpg = createTempUploadFile("fake-evidence-", ".jpg",
                "THIS_IS_NOT_A_VALID_JPEG_FILE".getBytes(StandardCharsets.UTF_8));
        Path validJpeg = createTempUploadFile("valid-evidence-", ".jpg",
                SeleniumTestDataFactory.createValidJpegBytes(64, 64));

        new LoginPage(driver, wait).loginAs(studentLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage detail = new EventDetailPage(driver, wait).open(eventId);

        // 1. Fake JPEG magic bytes rejected client-side
        detail.selectEvidenceFile(invalidFakeJpg);
        assertTrue(detail.getEvidenceFieldErrorText().contains("Tệp không phải ảnh JPEG/PNG hợp lệ"));

        // 2. Real JPEG accepted as PENDING (never ACCEPTED)
        detail.uploadEvidenceFile(validJpeg);
        String pendingText = detail.waitForEvidencePendingCardText();
        assertTrue(pendingText.contains("Đã nộp. Đang chờ Ban cán sự duyệt"));
        assertTrue(pendingText.contains("Chờ duyệt (PENDING)"));

        // 3. Student toggles "Xem ảnh đã nộp" -> SecureEvidenceImage renders valid blob: image
        detail.clickOwnEvidenceToggle();
        assertTrue(detail.waitForOwnEvidenceBlobImageLoaded(),
                "SecureEvidenceImage phải tải ảnh qua API proxy bảo mật và hiển thị blob: URL với naturalWidth > 0");
    }

    @Test
    @DisplayName("S2-ATT-03: Điểm danh hộ (Proxy) — SV A nộp ảnh cho SV B -> SV B thấy trạng thái PENDING kèm nhãn 'Điểm danh thay' [QE-19]")
    void s2Att03_proxyEvidenceUploadAndTargetSeesProxyBadge() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo cặp sinh viên submitter & target");
        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);

        String submitterLogin = "uiprx_s_" + UUID.randomUUID().toString().substring(0, 6);
        String targetLogin = "uiprx_t_" + UUID.randomUUID().toString().substring(0, 6);
        String targetCode = SeleniumTestDataFactory.uniqueStudentCode();

        UUID submitterId = DB.createTemporaryUser(
                submitterLogin, SeleniumConfig.demoPassword(), "SV Nộp Hộ E2E",
                SeleniumTestDataFactory.uniqueStudentCode(),
                UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID), "STUDENT", "ACTIVE"
        );
        UUID targetId = DB.createTemporaryUser(
                targetLogin, SeleniumConfig.demoPassword(), "SV Được Điểm Danh Hộ E2E",
                targetCode,
                UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID), "STUDENT", "ACTIVE"
        );
        trackUserForCleanup(submitterId);
        trackUserForCleanup(targetId);

        String eventId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.activeNowEventPayload(
                SeleniumTestDataFactory.uniqueTitle("Proxy Evidence E2E"),
                30,
                List.of(SeleniumConfig.CLASS_K49CNTT1_ID)
        ));
        apiRegisterStudent(apiLogin(submitterLogin), eventId);
        apiRegisterStudent(apiLogin(targetLogin), eventId);

        Path validPng = createTempUploadFile("proxy-evidence-", ".png",
                SeleniumTestDataFactory.createValidPngBytes(64, 64));

        // Submitter uploads proxy evidence for target studentCode
        LoginPage loginPage = new LoginPage(driver, wait);
        loginPage.loginAs(submitterLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage submitterDetail = new EventDetailPage(driver, wait).open(eventId);
        submitterDetail.submitProxyEvidence(targetCode, validPng);
        String submittedText = submitterDetail.waitForProxySubmittedCardText();
        assertTrue(submittedText.contains(targetCode));
        assertTrue(submittedText.contains("Chờ duyệt (PENDING)"));

        // Target student opens event detail -> sees PENDING card with "Điểm danh thay" badge
        clearBrowserStorage();
        loginPage.loginAs(targetLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage targetDetail = new EventDetailPage(driver, wait).open(eventId);
        assertTrue(targetDetail.waitForEvidencePendingCardText().contains("Chờ duyệt (PENDING)"));
        assertTrue(targetDetail.isAttendanceProxyBadgeVisible(), "SV được nộp hộ phải thấy badge 'Điểm danh thay'");
    }
}
