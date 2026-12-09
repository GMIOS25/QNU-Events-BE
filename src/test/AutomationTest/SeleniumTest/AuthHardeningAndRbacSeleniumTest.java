package SeleniumTest;

import SeleniumTest.config.BaseSeleniumTest;
import SeleniumTest.config.SeleniumConfig;
import SeleniumTest.pages.LayoutComponent;
import SeleniumTest.pages.LoginPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.JavascriptExecutor;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Sprint 2 Selenium Full-Stack E2E: 5-Role Auth Hardening (QE-30), Role-Scoped Navigation,
 * Cross-Role RequireRole Negative Matrix, RememberMe Silent Refresh & Logout-All.
 */
@Tag("selenium")
@DisplayName("Sprint 2 Selenium UI - Xác thực QE-30, Phân quyền 5 Vai trò & Bảo vệ Route")
class AuthHardeningAndRbacSeleniumTest extends BaseSeleniumTest {

    @Test
    @DisplayName("S2-AUTH-01: Cả 5 vai trò (STUDENT, CLASS_REPRESENTATIVE, EVENT_OWNER, CVHT, SYSTEM_ADMIN) hiển thị đúng sidebar & vai trò")
    void s2Auth01_allFiveRolesSidebarAndWorkspaceNavigation() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo tài khoản BCS tạm thời");
        String bcsLogin = "uibcs_" + UUID.randomUUID().toString().substring(0, 8);
        UUID bcsUserId = DB.createTemporaryUser(
                bcsLogin, SeleniumConfig.demoPassword(), "Ban Cán Sự E2E",
                "4998" + String.format("%06d", Math.abs(bcsLogin.hashCode()) % 1_000_000),
                UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID),
                List.of("STUDENT", "CLASS_REPRESENTATIVE"), "ACTIVE"
        );
        trackUserForCleanup(bcsUserId);

        LoginPage loginPage = new LoginPage(driver, wait);
        LayoutComponent layout = new LayoutComponent(driver, wait);

        // 1. STUDENT
        loginPage.loginAs(SeleniumConfig.STUDENT_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        assertTrue(layout.getHeaderText().contains("Sinh viên"));
        assertTrue(layout.hasSidebarHref("/events"));
        assertTrue(layout.hasSidebarHref("/history"));
        assertFalse(layout.hasSidebarHref("/review"));
        assertFalse(layout.hasSidebarHref("/advisor/appeals"));
        assertFalse(layout.hasSidebarHref("/owner/appeals"));
        assertFalse(layout.hasSidebarHref("/admin/assignments"));
        assertFalse(layout.hasSidebarHref("/admin/imports"));

        // 2. CLASS_REPRESENTATIVE (dual-role STUDENT + CLASS_REPRESENTATIVE)
        clearBrowserStorage();
        loginPage.loginAs(bcsLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");
        assertTrue(layout.getHeaderText().contains("Ban cán sự"));
        assertTrue(layout.hasSidebarHref("/review"));
        assertTrue(layout.hasSidebarHref("/history"));
        assertFalse(layout.hasSidebarHref("/admin/imports"));
        assertFalse(layout.hasSidebarHref("/advisor/appeals"));

        // 3. EVENT_OWNER
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        assertTrue(layout.getHeaderText().contains("Ban tổ chức"));
        assertTrue(layout.hasSidebarHref("/events/new"));
        assertTrue(layout.hasSidebarHref("/owner/appeals"));
        assertFalse(layout.hasSidebarHref("/history"));
        assertFalse(layout.hasSidebarHref("/review"));
        assertFalse(layout.hasSidebarHref("/advisor/appeals"));
        assertFalse(layout.hasSidebarHref("/admin/assignments"));

        // 4. CVHT
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.CVHT_01, SeleniumConfig.demoPassword());
        waitForPath("/advisor/appeals");
        assertTrue(layout.getHeaderText().contains("Cố vấn học tập"));
        assertTrue(layout.hasSidebarHref("/advisor/appeals"));
        assertFalse(layout.hasSidebarHref("/owner/appeals"));
        assertFalse(layout.hasSidebarHref("/review"));
        assertFalse(layout.hasSidebarHref("/admin/imports"));

        // 5. SYSTEM_ADMIN
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.ADMIN_01, SeleniumConfig.demoPassword());
        waitForPath("/admin/assignments");
        assertTrue(layout.getHeaderText().contains("Quản trị hệ thống"));
        assertTrue(layout.hasSidebarHref("/admin/assignments"));
        assertTrue(layout.hasSidebarHref("/admin/imports"));
        assertFalse(layout.hasSidebarHref("/events"));
        assertFalse(layout.hasSidebarHref("/review"));
        assertFalse(layout.hasSidebarHref("/events/new"));
        assertFalse(layout.hasSidebarHref("/history"));
    }

    @Test
    @DisplayName("S2-AUTH-02: Ma trận chặn truy cập trái vai trò (RequireRole -> /unauthorized) trên tất cả route Sprint 2")
    void s2Auth02_fiveRoleNegativeRouteGuardMatrix() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo tài khoản BCS tạm thời");
        String bcsLogin = "uibcsneg_" + UUID.randomUUID().toString().substring(0, 8);
        UUID bcsUserId = DB.createTemporaryUser(
                bcsLogin, SeleniumConfig.demoPassword(), "BCS Negative E2E",
                null, UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID),
                List.of("CLASS_REPRESENTATIVE"), "ACTIVE"
        );
        trackUserForCleanup(bcsUserId);

        LoginPage loginPage = new LoginPage(driver, wait);

        // STUDENT blocked from review, advisor/owner appeals, admin console, owner create
        loginPage.loginAs(SeleniumConfig.STUDENT_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        for (String forbidden : List.of("/review", "/advisor/appeals", "/owner/appeals", "/admin/assignments", "/admin/imports", "/events/new")) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }

        // CLASS_REPRESENTATIVE (pure) blocked from history, appeals, admin, owner
        clearBrowserStorage();
        loginPage.loginAs(bcsLogin, SeleniumConfig.demoPassword());
        waitForPath("/review");
        for (String forbidden : List.of("/history", "/advisor/appeals", "/owner/appeals", "/admin/assignments", "/admin/imports", "/events/new")) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }
        // Allowed on /review
        openPath("/review");
        waitForPath("/review");

        // EVENT_OWNER blocked from history, review, advisor appeals, admin
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        for (String forbidden : List.of("/history", "/review", "/advisor/appeals", "/admin/assignments", "/admin/imports")) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }

        // CVHT blocked from history, review, owner appeals, admin, create event
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.CVHT_01, SeleniumConfig.demoPassword());
        waitForPath("/advisor/appeals");
        for (String forbidden : List.of("/history", "/review", "/owner/appeals", "/admin/assignments", "/admin/imports", "/events/new")) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }

        // SYSTEM_ADMIN blocked from events, student history, review, appeals, create event
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.ADMIN_01, SeleniumConfig.demoPassword());
        waitForPath("/admin/assignments");
        for (String forbidden : List.of("/events", "/history", "/review", "/advisor/appeals", "/owner/appeals", "/events/new")) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }
    }

    @Test
    @DisplayName("S2-AUTH-03: RememberMe giữ phiên qua Refresh Cookie (không lưu JWT trong localStorage) và Logout-All thu hồi toàn bộ phiên")
    void s2Auth03_rememberMeSilentRefreshAndLogoutAll() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo tài khoản sinh viên tạm thời");
        String tempLogin = "uirem_" + UUID.randomUUID().toString().substring(0, 8);
        UUID userId = DB.createTemporaryUser(
                tempLogin, SeleniumConfig.demoPassword(), "SV RememberMe E2E",
                null, UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID), "STUDENT", "ACTIVE"
        );
        trackUserForCleanup(userId);

        LoginPage loginPage = new LoginPage(driver, wait);
        loginPage.loginAs(tempLogin, SeleniumConfig.demoPassword(), true);
        waitForPath("/events");

        // A-AUTH-02: JWT lives ONLY in sessionStorage, NEVER in localStorage
        assertNotNull(getSessionStorage("qnu_events_access_token"));
        assertNull(getLocalStorage("qnu_events_access_token"), "Không được lưu raw JWT trong localStorage dù bật rememberMe");
        assertNull(getLocalStorage("qnu_events_user_info"));

        // Clear sessionStorage ONLY (keep HttpOnly qnu_refresh & XSRF-TOKEN cookies) -> reload recovers session silently
        ((JavascriptExecutor) driver).executeScript("window.sessionStorage.clear();");
        driver.navigate().refresh();
        waitForPath("/events");
        wait.until(d -> getSessionStorage("qnu_events_access_token") != null);

        LayoutComponent layout = new LayoutComponent(driver, wait);
        assertTrue(layout.getHeaderText().contains("SV RememberMe E2E"));

        // Logout-All via sidebar button + ConfirmDialog revokes cookies & redirects to /login
        layout.clickLogoutAllButton();
        assertTrue(layout.getLogoutDialogTitle().contains("Đăng xuất khỏi tất cả thiết bị"));
        layout.confirmLogoutAllDialog();
        waitForPath("/login");
        assertNull(getSessionStorage("qnu_events_access_token"));

        // Navigating back to /events stays redirected to /login
        openPath("/events");
        waitForPath("/login");
    }
}
