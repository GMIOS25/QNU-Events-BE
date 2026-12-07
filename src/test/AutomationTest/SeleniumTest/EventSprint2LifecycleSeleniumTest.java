package SeleniumTest;

import SeleniumTest.config.BaseSeleniumTest;
import SeleniumTest.config.SeleniumConfig;
import SeleniumTest.config.SeleniumTestDataFactory;
import SeleniumTest.pages.EventDetailPage;
import SeleniumTest.pages.EventFormPage;
import SeleniumTest.pages.EventsPage;
import SeleniumTest.pages.LoginPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sprint 2 Selenium Full-Stack E2E: Event Form Extensions & Quota Pools (QE-12),
 * EventControlPanel Registration/Attendance Gate Toggles & Event Cancellation (QE-32).
 */
@Tag("selenium")
@DisplayName("Sprint 2 Selenium UI - Mở rộng Form Sự kiện, Pool Giữ chỗ, Điều khiển Trạng thái & Hủy Sự kiện")
class EventSprint2LifecycleSeleniumTest extends BaseSeleniumTest {

    private static final DateTimeFormatter LOCAL_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    @Test
    @DisplayName("S2-EVT-01: Tạo & công bố sự kiện GPS kèm danh mục hoạt động, metadata mở rộng và Pool giữ chỗ (QE-12 / QE-55)")
    void s2Evt01_createAndPublishEventWithCategoriesMetadataGpsAndPools() {
        new LoginPage(driver, wait).loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventFormPage form = new EventFormPage(driver, wait).openCreate();
        List<String> categories = form.getActivityTypeOptions();
        assertTrue(categories.size() >= 8, "Danh mục hoạt động phải nạp đủ 8 loại từ /api/v1/activity-categories");
        assertTrue(categories.contains("Workshop"));

        LocalDateTime tomorrow = LocalDateTime.now().plusDays(1).withHour(9).withMinute(0);
        String title = SeleniumTestDataFactory.uniqueTitle("Workshop GPS & Pools E2E");

        form.setTitle(title)
                .setDescription("Sự kiện kiểm thử toàn bộ mở rộng QE-12 và cấu hình GPS QE-55.")
                .setLocation("Sân vận động ĐH Quy Nhơn")
                .setQuotaTotal(40)
                .setOrganizerUnit("Khoa Công nghệ thông tin")
                .setParticipationFee("Miễn phí")
                .setParticipationConditions("Mang theo thẻ sinh viên.")
                .setStartAt(tomorrow.format(LOCAL_FMT))
                .setEndAt(tomorrow.plusHours(3).format(LOCAL_FMT))
                .setRegistrationDeadline(tomorrow.minusHours(1).format(LOCAL_FMT))
                .setAttendanceOpenAt(tomorrow.minusMinutes(15).format(LOCAL_FMT))
                .setAttendanceCloseAt(tomorrow.plusHours(3).format(LOCAL_FMT))
                .selectAttendanceMethod("GPS")
                .setGpsConfig(SeleniumTestDataFactory.QNU_VENUE_LAT, SeleniumTestDataFactory.QNU_VENUE_LNG, 75)
                .setAllowOfflineSync(false)
                .setActivityType("Workshop")
                .setActivityPoints(8)
                .toggleClassByCode("K49CNTT1")
                .toggleClassByCode("K49CNTT2")
                .addAndConfigurePool(1, "LOP", "K49CNTT1", 20, 1, true, false)
                .addAndConfigurePool(2, "ALL", null, 20, 2, false, true)
                .clickSubmit();

        waitForUrlContains("/events/");
        wait.until(d -> !d.getCurrentUrl().endsWith("/new"));
        String url = driver.getCurrentUrl();
        String eventId = url.substring(url.lastIndexOf("/events/") + "/events/".length()).replaceAll("/.*", "");
        trackEventForCleanup(eventId);

        EventDetailPage detail = new EventDetailPage(driver, wait).waitUntilReady();
        String mainText = detail.getMainText();
        assertTrue(mainText.contains(title));
        assertTrue(mainText.contains("Khoa Công nghệ thông tin"));
        assertTrue(mainText.contains("Miễn phí"));
        assertTrue(mainText.contains("Mang theo thẻ sinh viên."));
        assertTrue(mainText.contains("Không được phép"));

        String poolsText = detail.getPoolsTableText();
        assertTrue(poolsText.contains("K49CNTT1"));
        assertTrue(poolsText.contains("0/20"));
        assertTrue(poolsText.contains("Toàn trường"));

        // Preview modal displays GPS & pools, publish succeeds and hides QR button (GPS method)
        detail.clickPreviewAndPublish();
        String previewText = detail.waitForPreviewModalText();
        assertTrue(previewText.contains("Điểm danh GPS:"));
        assertTrue(previewText.contains("75 m"));
        assertTrue(previewText.contains("Pool giữ chỗ:"));
        detail.toggleConfirmPublishCheckbox();
        detail.clickConfirmPublish();

        wait.until(d -> detail.getMainText().contains("Đã công bố"));
        assertFalse(detail.isOpenQrScreenButtonVisible(), "Sự kiện GPS không được hiển thị nút 'Màn hình chiếu QR'");
        assertTrue(detail.isControlPanelVisible(), "Owner phải thấy Bảng điều khiển sự kiện sau khi công bố");
    }

    @Test
    @DisplayName("S2-EVT-02: Bảng điều khiển sự kiện đóng/mở đăng ký (CLOSE_REG/OPEN_REG) và đóng/mở lại điểm danh trong khung (CLOSE_ATT/AUTO_ATT) [QE-32]")
    void s2Evt02_controlPanelRegistrationAndAttendanceGateToggles() {
        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String title = SeleniumTestDataFactory.uniqueTitle("Control Panel Gates E2E");
        String eventId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.activeNowEventPayload(
                title, 30, List.of(SeleniumConfig.CLASS_K49CNTT1_ID)));

        new LoginPage(driver, wait).loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage detail = new EventDetailPage(driver, wait).open(eventId);
        assertTrue(detail.isControlPanelVisible());
        assertTrue(detail.getControlPanelText().contains("Đang mở đăng ký"));
        assertTrue(detail.getControlPanelText().contains("Đang điểm danh"));

        // Close registration -> Reopen registration
        detail.clickControlPanelAction("Đóng đăng ký");
        wait.until(d -> detail.getControlPanelText().contains("Đã đóng đăng ký"));
        detail.clickControlPanelAction("Mở đăng ký");
        wait.until(d -> detail.getControlPanelText().contains("Đang mở đăng ký"));

        // Close attendance manually -> Reopen attendance (AUTO_ATT)
        detail.clickControlPanelAction("Đóng điểm danh");
        wait.until(d -> detail.getControlPanelText().contains("Đã đóng điểm danh"));
        detail.clickControlPanelAction("Mở lại điểm danh");
        wait.until(d -> detail.getControlPanelText().contains("Đang điểm danh"));
    }

    @Test
    @DisplayName("S2-EVT-03: Hủy sự kiện PUBLISHED validate lý do 10–500 ký tự, xác nhận dialog, hiện EventCancelNotice và ẩn khỏi sinh viên [QE-32]")
    void s2Evt03_cancelPublishedEventValidatesReasonAndHidesFromStudent() {
        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String sv1Token = apiLogin(SeleniumConfig.STUDENT_01);
        String title = SeleniumTestDataFactory.uniqueTitle("Cancel Event Flow E2E");
        String eventId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.validFutureEventPayload(
                title, 20, List.of(SeleniumConfig.CLASS_K49CNTT1_ID)));
        apiRegisterStudent(sv1Token, eventId);

        new LoginPage(driver, wait).loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage detail = new EventDetailPage(driver, wait).open(eventId);

        // Short reason (< 10 chars) blocked client-side
        detail.fillCancelEventReason("Quá ngắn");
        detail.clickCancelEventButton();
        assertTrue(detail.getControlPanelText().contains("Lý do hủy sự kiện phải từ 10 đến 500 ký tự."));

        // Valid reason -> confirm dialog names 1 registered student -> cancel succeeds
        String cancelReason = "Hội trường đang bảo trì hệ thống điện khẩn cấp.";
        detail.fillCancelEventReason(cancelReason);
        detail.clickCancelEventButton();
        String dialogText = detail.waitForDialogText();
        assertTrue(dialogText.contains("1 sinh viên đã đăng ký"));
        detail.confirmCancelEventDialog();

        detail.waitForEventCancelledNotice();
        assertTrue(detail.getMainText().contains(cancelReason));
        assertFalse(detail.isControlPanelVisible(), "Sự kiện đã hủy không được còn Bảng điều khiển sự kiện");

        // Student cannot see cancelled event in /events or /events/:id
        clearBrowserStorage();
        new LoginPage(driver, wait).loginAs(SeleniumConfig.STUDENT_01, SeleniumConfig.demoPassword());
        EventsPage eventsPage = new EventsPage(driver, wait).waitUntilLoaded();
        eventsPage.search(title);
        wait.until(d -> eventsPage.getMainText().contains("Không tìm thấy sự kiện phù hợp"));

        EventDetailPage studentDetail = new EventDetailPage(driver, wait).open(eventId);
        assertTrue(studentDetail.isErrorBannerVisible(), "Sinh viên truy cập trực tiếp sự kiện đã hủy phải thấy banner lỗi");
    }
}
