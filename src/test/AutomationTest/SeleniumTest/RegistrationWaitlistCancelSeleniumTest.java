package SeleniumTest;

import SeleniumTest.config.BaseSeleniumTest;
import SeleniumTest.config.SeleniumConfig;
import SeleniumTest.config.SeleniumTestDataFactory;
import SeleniumTest.pages.EventDetailPage;
import SeleniumTest.pages.LoginPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Sprint 2 Selenium Full-Stack E2E: Pool Allocation, FIFO Waiting List Join (QE-29/QE-39),
 * Registration Cancel > 12h with Auto-Promotion, and 12h Cutoff Guard / Waitlist Exemption (QE-40).
 */
@Tag("selenium")
@DisplayName("Sprint 2 Selenium UI - Pool Giữ chỗ, Danh sách chờ FIFO & Hủy đăng ký mốc 12 giờ")
class RegistrationWaitlistCancelSeleniumTest extends BaseSeleniumTest {

    @Test
    @DisplayName("S2-REG-01: Đăng ký theo Pool, SV #2 vào WAITING_LIST (#1), SV #1 hủy trước mốc 12h -> SV #2 tự động đôn lên REGISTERED")
    void s2Reg01_poolWaitlistAndAutoPromoteOnCancelOver12h() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo 2 sinh viên độc lập & xác minh auto-promote");
        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);

        String svA = "uiwl_a_" + UUID.randomUUID().toString().substring(0, 6);
        String svB = "uiwl_b_" + UUID.randomUUID().toString().substring(0, 6);
        UUID svAId = DB.createTemporaryUser(svA, SeleniumConfig.demoPassword(), "SV Hàng Chờ A",
                SeleniumTestDataFactory.uniqueStudentCode(), UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID), "STUDENT", "ACTIVE");
        UUID svBId = DB.createTemporaryUser(svB, SeleniumConfig.demoPassword(), "SV Hàng Chờ B",
                SeleniumTestDataFactory.uniqueStudentCode(), UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID), "STUDENT", "ACTIVE");
        trackUserForCleanup(svAId);
        trackUserForCleanup(svBId);

        Map<String, Object> payload = SeleniumTestDataFactory.futureOver24hEventPayload(
                SeleniumTestDataFactory.uniqueTitle("Pool Waitlist Promote E2E"),
                1,
                List.of(SeleniumConfig.CLASS_K49CNTT1_ID)
        );
        payload.put("pools", List.of(
                SeleniumTestDataFactory.poolSpec("LOP", "K49CNTT1", 1, 1, false, true)
        ));
        String eventId = apiCreateAndPublishEvent(ownerToken, payload);

        // Student A registers via UI -> official REGISTERED seat in LOP pool (1/1)
        LoginPage loginPage = new LoginPage(driver, wait);
        loginPage.loginAs(svA, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage detailA = new EventDetailPage(driver, wait).open(eventId);
        detailA.clickRegisterButton();
        detailA.waitForRegisteredSuccess();
        assertTrue(detailA.isCancelRegistrationButtonVisible());
        assertTrue(detailA.isCancelRegistrationButtonEnabled(), "Hủy đăng ký trước mốc 12h phải được bật");

        // Student B opens same event -> sees full pool & joins WAITING_LIST (#1)
        clearBrowserStorage();
        loginPage.loginAs(svB, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage detailB = new EventDetailPage(driver, wait).open(eventId);
        assertTrue(detailB.isJoinWaitlistButtonVisible());
        detailB.clickJoinWaitlistButton();
        detailB.waitForWaitlistPanel();
        assertTrue(detailB.getWaitlistPositionText().contains("#1"));

        // Student A cancels (> 12h) via CancelRegistrationDialog -> transitions to CANCELLED
        clearBrowserStorage();
        loginPage.loginAs(svA, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage detailAAfter = new EventDetailPage(driver, wait).open(eventId);
        detailAAfter.clickCancelRegistrationButton();
        assertTrue(detailAAfter.waitForDialogText().contains("Xác nhận hủy đăng ký"));
        detailAAfter.confirmCancelRegistrationDialog();
        wait.until(d -> detailAAfter.getStatusBannerText().contains("Đã hủy đăng ký thành công"));
        assertTrue(detailAAfter.getMainText().contains("Bạn đã hủy đăng ký sự kiện này trước đó."));

        // Student B is automatically promoted from WAITING_LIST -> REGISTERED (both DB & UI)
        assertEquals("REGISTERED", DB.getRegistrationStatus(UUID.fromString(eventId), svBId),
                "BE phải tự động đôn sinh viên đầu danh sách chờ lên REGISTERED");

        clearBrowserStorage();
        loginPage.loginAs(svB, SeleniumConfig.demoPassword());
        waitForPath("/events");

        detailB = new EventDetailPage(driver, wait).open(eventId);
        detailB.waitForRegisteredSuccess();
        assertTrue(detailB.getMainText().contains("Bạn đã giữ chỗ thành công!"));
    }

    @Test
    @DisplayName("S2-REG-02: Trong vòng 12h trước giờ bắt đầu — REGISTERED bị khóa hủy (disabled + notice), WAITING_LIST vẫn hủy được (miễn mốc 12h)")
    void s2Reg02_within12hCutoffBlocksRegisteredButExemptsWaitlist() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo 2 sinh viên độc lập");
        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);

        String svReg = "uic12_r_" + UUID.randomUUID().toString().substring(0, 6);
        String svWl = "uic12_w_" + UUID.randomUUID().toString().substring(0, 6);
        UUID svRegId = DB.createTemporaryUser(svReg, SeleniumConfig.demoPassword(), "SV Cutoff Registered",
                SeleniumTestDataFactory.uniqueStudentCode(), UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID), "STUDENT", "ACTIVE");
        UUID svWlId = DB.createTemporaryUser(svWl, SeleniumConfig.demoPassword(), "SV Cutoff Waitlist",
                SeleniumTestDataFactory.uniqueStudentCode(), UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID), "STUDENT", "ACTIVE");
        trackUserForCleanup(svRegId);
        trackUserForCleanup(svWlId);

        String eventId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.nearStartWithin12hEventPayload(
                SeleniumTestDataFactory.uniqueTitle("Cutoff 12h Guard E2E"), 1, List.of(SeleniumConfig.CLASS_K49CNTT1_ID)));

        String svRegToken = apiLogin(svReg);
        String svWlToken = apiLogin(svWl);
        assertEquals("REGISTERED", apiRegisterStudentResponse(svRegToken, eventId).path("status").asText());
        assertEquals("WAITING_LIST", apiRegisterStudentResponse(svWlToken, eventId).path("status").asText());

        // REGISTERED student inside 12h cutoff -> cancel button disabled & 12h notice shown
        LoginPage loginPage = new LoginPage(driver, wait);
        loginPage.loginAs(svReg, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage regDetail = new EventDetailPage(driver, wait).open(eventId);
        regDetail.waitForRegisteredSuccess();
        assertTrue(regDetail.isCancelRegistrationButtonVisible());
        assertFalse(regDetail.isCancelRegistrationButtonEnabled(), "Nút Hủy đăng ký phải bị disable trong vòng 12h");
        assertTrue(regDetail.getCancelCutoffNoticeText().contains("đã quá mốc 12 giờ trước khi sự kiện bắt đầu"));

        // WAITING_LIST student inside 12h cutoff -> exempt from 12h cutoff, warns about FIFO loss & cancels
        clearBrowserStorage();
        loginPage.loginAs(svWl, SeleniumConfig.demoPassword());
        waitForPath("/events");

        EventDetailPage wlDetail = new EventDetailPage(driver, wait).open(eventId);
        wlDetail.waitForWaitlistPanel();
        assertTrue(wlDetail.isCancelRegistrationButtonEnabled(), "WAITING_LIST được miễn mốc 12h nên nút Hủy phải enabled");
        wlDetail.clickCancelRegistrationButton();
        String dialogText = wlDetail.waitForDialogText();
        assertTrue(dialogText.contains("Xác nhận rời danh sách chờ"));
        assertTrue(dialogText.contains("FIFO"));
        wlDetail.confirmCancelRegistrationDialog();

        wait.until(d -> wlDetail.getStatusBannerText().contains("Đã rời danh sách chờ thành công."));
        assertEquals("CANCELLED", DB.getRegistrationStatus(UUID.fromString(eventId), svWlId));
    }
}
