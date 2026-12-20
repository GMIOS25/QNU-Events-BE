package SeleniumTest;

import SeleniumTest.config.BaseSeleniumTest;
import SeleniumTest.config.SeleniumConfig;
import SeleniumTest.config.SeleniumTestDataFactory;
import SeleniumTest.pages.LayoutComponent;
import SeleniumTest.pages.LoginPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.support.ui.ExpectedConditions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * QE-51 / Subsumed QE-50 (NFR-QUAL-009):
 * Sprint 3 Full-Stack Selenium E2E Negative RBAC &amp; Data-Scope Guards across all 5 roles
 * and all 14+ protected Frontend routes (including /calendar, /owner/restrictions, /admin/users,
 * /admin/audit-logs, /admin/exports, /change-password).
 */
@Tag("selenium")
@DisplayName("Sprint 3 Selenium UI - Kiểm thử phủ định phân quyền 5 vai trò & Route Guard (QE-50)")
class RbacFiveRoleNegativeSeleniumTest extends BaseSeleniumTest {

    private static final List<String> ANONYMOUS_PROTECTED_ROUTES = List.of(
            "/events",
            "/events/new",
            "/calendar",
            "/history",
            "/review",
            "/advisor/appeals",
            "/owner/appeals",
            "/owner/restrictions",
            "/admin/users",
            "/admin/assignments",
            "/admin/imports",
            "/admin/audit-logs",
            "/admin/exports",
            "/change-password"
    );

    private void saveEvidenceScreenshot(String fileName) {
        String configuredDir = System.getProperty("rbac.evidence.dir");
        if (configuredDir == null || configuredDir.isBlank()) {
            return;
        }
        try {
            Path dir = Path.of(configuredDir.trim());
            Files.createDirectories(dir);
            byte[] png = ((TakesScreenshot) driver).getScreenshotAs(OutputType.BYTES);
            Files.write(dir.resolve(fileName), png);
        } catch (Exception ignored) {
        }
    }

    @Test
    @DisplayName("RBAC-UI-01: Khách chưa đăng nhập bị chuyển hướng /login trên toàn bộ 14 route bảo vệ Sprint 3")
    void rbacUi01_anonymousRedirectedToLoginAcrossAllProtectedRoutes() {
        for (String route : ANONYMOUS_PROTECTED_ROUTES) {
            openPath(route);
            waitForPath("/login");
        }
        saveEvidenceScreenshot("RBAC-UI-01_Anonymous_RedirectLogin.png");
    }

    @Test
    @DisplayName("RBAC-UI-02: Ma trận chặn trái vai trò (/unauthorized) cho cả 5 vai trò trên 15 route Sprint 3")
    void rbacUi02_allFiveRolesNegativeRouteGuardsAcrossSprint3Routes() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo tài khoản pure CLASS_REPRESENTATIVE tạm");
        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String eventId = apiCreateAndPublishEvent(
                ownerToken,
                SeleniumTestDataFactory.validFutureEventPayload(
                        SeleniumTestDataFactory.uniqueTitle("[QE51-UI] Guard Target"),
                        20,
                        List.of(SeleniumConfig.CLASS_K49CNTT1_ID)
                )
        );
        String editRoute = "/events/" + eventId + "/edit";
        String qrRoute = "/events/" + eventId + "/qr";

        String bcsLogin = "uiqe51bcs_" + UUID.randomUUID().toString().substring(0, 8);
        UUID bcsUserId = DB.createTemporaryUser(
                bcsLogin, SeleniumConfig.demoPassword(), "Pure BCS QE51",
                null, UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID),
                List.of("CLASS_REPRESENTATIVE"), "ACTIVE"
        );
        trackUserForCleanup(bcsUserId);

        LoginPage loginPage = new LoginPage(driver, wait);

        // 1. STUDENT
        loginPage.loginAs(SeleniumConfig.STUDENT_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        for (String forbidden : List.of(
                "/events/new", editRoute, qrRoute, "/review",
                "/advisor/appeals", "/owner/appeals", "/owner/restrictions",
                "/admin/users", "/admin/assignments", "/admin/imports", "/admin/audit-logs", "/admin/exports"
        )) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }
        saveEvidenceScreenshot("RBAC-UI-02_STUDENT_Unauthorized.png");

        // 2. CLASS_REPRESENTATIVE (pure)
        clearBrowserStorage();
        loginPage.loginAs(bcsLogin, SeleniumConfig.demoPassword());
        waitForPath("/review");
        for (String forbidden : List.of(
                "/events/new", editRoute, qrRoute, "/calendar", "/history",
                "/advisor/appeals", "/owner/appeals", "/owner/restrictions",
                "/admin/users", "/admin/assignments", "/admin/imports", "/admin/audit-logs", "/admin/exports"
        )) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }
        saveEvidenceScreenshot("RBAC-UI-02_BCS_Unauthorized.png");

        // 3. CVHT
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.CVHT_01, SeleniumConfig.demoPassword());
        waitForPath("/advisor/appeals");
        for (String forbidden : List.of(
                "/events/new", editRoute, qrRoute, "/history", "/review",
                "/owner/appeals", "/owner/restrictions",
                "/admin/users", "/admin/assignments", "/admin/imports", "/admin/audit-logs", "/admin/exports"
        )) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }
        saveEvidenceScreenshot("RBAC-UI-02_CVHT_Unauthorized.png");

        // 4. EVENT_OWNER
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        for (String forbidden : List.of(
                "/history", "/review", "/advisor/appeals",
                "/admin/users", "/admin/assignments", "/admin/imports", "/admin/audit-logs", "/admin/exports"
        )) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }
        saveEvidenceScreenshot("RBAC-UI-02_EVENT_OWNER_Unauthorized.png");

        // 5. SYSTEM_ADMIN
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.ADMIN_01, SeleniumConfig.demoPassword());
        waitForPath("/admin/assignments");
        for (String forbidden : List.of(
                "/events", "/events/new", editRoute, qrRoute, "/calendar",
                "/history", "/review", "/advisor/appeals", "/owner/appeals", "/owner/restrictions"
        )) {
            openPath(forbidden);
            waitForPath("/unauthorized");
        }
        saveEvidenceScreenshot("RBAC-UI-02_SYSTEM_ADMIN_Unauthorized.png");
    }

    @Test
    @DisplayName("RBAC-UI-03: Cô lập thanh điều hướng Sidebar Sprint 3 cho đủ 5 vai trò (không lộ mục trái quyền)")
    void rbacUi03_allFiveRolesSidebarNavigationIsolation() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo tài khoản BCS tạm");
        String dualBcsLogin = "uiqe51dbcs_" + UUID.randomUUID().toString().substring(0, 8);
        UUID dualBcsId = DB.createTemporaryUser(
                dualBcsLogin, SeleniumConfig.demoPassword(), "Dual BCS QE51",
                "4996" + String.format("%06d", Math.abs(dualBcsLogin.hashCode()) % 1_000_000),
                UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID),
                List.of("STUDENT", "CLASS_REPRESENTATIVE"), "ACTIVE"
        );
        trackUserForCleanup(dualBcsId);

        LoginPage loginPage = new LoginPage(driver, wait);
        LayoutComponent layout = new LayoutComponent(driver, wait);

        // 1. STUDENT
        loginPage.loginAs(SeleniumConfig.STUDENT_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        assertTrue(layout.hasSidebarHref("/events"));
        assertTrue(layout.hasSidebarHref("/calendar"));
        assertTrue(layout.hasSidebarHref("/history"));
        assertFalse(layout.hasSidebarHref("/events/new"));
        assertFalse(layout.hasSidebarHref("/review"));
        assertFalse(layout.hasSidebarHref("/advisor/appeals"));
        assertFalse(layout.hasSidebarHref("/owner/appeals"));
        assertFalse(layout.hasSidebarHref("/owner/restrictions"));
        assertFalse(layout.hasSidebarHref("/admin/users"));
        assertFalse(layout.hasSidebarHref("/admin/audit-logs"));
        assertFalse(layout.hasSidebarHref("/admin/exports"));
        saveEvidenceScreenshot("RBAC-UI-03_Sidebar_STUDENT.png");

        // 2. CLASS_REPRESENTATIVE (dual STUDENT + CLASS_REPRESENTATIVE)
        clearBrowserStorage();
        loginPage.loginAs(dualBcsLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");
        assertTrue(layout.hasSidebarHref("/events"));
        assertTrue(layout.hasSidebarHref("/calendar"));
        assertTrue(layout.hasSidebarHref("/history"));
        assertTrue(layout.hasSidebarHref("/review"));
        assertFalse(layout.hasSidebarHref("/events/new"));
        assertFalse(layout.hasSidebarHref("/advisor/appeals"));
        assertFalse(layout.hasSidebarHref("/owner/appeals"));
        assertFalse(layout.hasSidebarHref("/owner/restrictions"));
        assertFalse(layout.hasSidebarHref("/admin/users"));
        assertFalse(layout.hasSidebarHref("/admin/audit-logs"));
        assertFalse(layout.hasSidebarHref("/admin/exports"));
        saveEvidenceScreenshot("RBAC-UI-03_Sidebar_BCS.png");

        // 3. CVHT
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.CVHT_01, SeleniumConfig.demoPassword());
        waitForPath("/advisor/appeals");
        assertTrue(layout.hasSidebarHref("/events"));
        assertTrue(layout.hasSidebarHref("/calendar"));
        assertTrue(layout.hasSidebarHref("/advisor/appeals"));
        assertFalse(layout.hasSidebarHref("/events/new"));
        assertFalse(layout.hasSidebarHref("/history"));
        assertFalse(layout.hasSidebarHref("/review"));
        assertFalse(layout.hasSidebarHref("/owner/appeals"));
        assertFalse(layout.hasSidebarHref("/owner/restrictions"));
        assertFalse(layout.hasSidebarHref("/admin/users"));
        assertFalse(layout.hasSidebarHref("/admin/audit-logs"));
        assertFalse(layout.hasSidebarHref("/admin/exports"));
        saveEvidenceScreenshot("RBAC-UI-03_Sidebar_CVHT.png");

        // 4. EVENT_OWNER
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        assertTrue(layout.hasSidebarHref("/events"));
        assertTrue(layout.hasSidebarHref("/events/new"));
        assertTrue(layout.hasSidebarHref("/calendar"));
        assertTrue(layout.hasSidebarHref("/owner/appeals"));
        assertTrue(layout.hasSidebarHref("/owner/restrictions"));
        assertFalse(layout.hasSidebarHref("/history"));
        assertFalse(layout.hasSidebarHref("/review"));
        assertFalse(layout.hasSidebarHref("/advisor/appeals"));
        assertFalse(layout.hasSidebarHref("/admin/users"));
        assertFalse(layout.hasSidebarHref("/admin/assignments"));
        assertFalse(layout.hasSidebarHref("/admin/imports"));
        assertFalse(layout.hasSidebarHref("/admin/audit-logs"));
        assertFalse(layout.hasSidebarHref("/admin/exports"));
        saveEvidenceScreenshot("RBAC-UI-03_Sidebar_EVENT_OWNER.png");

        // 5. SYSTEM_ADMIN
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.ADMIN_01, SeleniumConfig.demoPassword());
        waitForPath("/admin/assignments");
        assertTrue(layout.hasSidebarHref("/admin/users"));
        assertTrue(layout.hasSidebarHref("/admin/assignments"));
        assertTrue(layout.hasSidebarHref("/admin/imports"));
        assertTrue(layout.hasSidebarHref("/admin/audit-logs"));
        assertTrue(layout.hasSidebarHref("/admin/exports"));
        assertFalse(layout.hasSidebarHref("/events"));
        assertFalse(layout.hasSidebarHref("/events/new"));
        assertFalse(layout.hasSidebarHref("/calendar"));
        assertFalse(layout.hasSidebarHref("/history"));
        assertFalse(layout.hasSidebarHref("/review"));
        assertFalse(layout.hasSidebarHref("/advisor/appeals"));
        assertFalse(layout.hasSidebarHref("/owner/appeals"));
        assertFalse(layout.hasSidebarHref("/owner/restrictions"));
        saveEvidenceScreenshot("RBAC-UI-03_Sidebar_SYSTEM_ADMIN.png");
    }

    @Test
    @DisplayName("RBAC-UI-04: Chặn URL trực tiếp sai phạm vi (404 SV khác lớp/DRAFT/khác Owner) và guard đổi mật khẩu bắt buộc")
    void rbacUi04_crossScopeDirectUrl404AndMustChangePasswordGuard() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo tài khoản must_change_password tạm");
        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String draftId = apiCreateDraftEvent(
                ownerToken,
                SeleniumTestDataFactory.validFutureEventPayload(
                        SeleniumTestDataFactory.uniqueTitle("[QE51-UI] Hidden Draft"),
                        20,
                        List.of(SeleniumConfig.CLASS_K49CNTT1_ID)
                )
        );
        String pubId = apiCreateAndPublishEvent(
                ownerToken,
                SeleniumTestDataFactory.validFutureEventPayload(
                        SeleniumTestDataFactory.uniqueTitle("[QE51-UI] Class1 Only"),
                        20,
                        List.of(SeleniumConfig.CLASS_K49CNTT1_ID)
                )
        );

        LoginPage loginPage = new LoginPage(driver, wait);

        // 1. sv003 (K49CNTT2) opening K49CNTT1 event directly -> 404/no permission, no register button
        loginPage.loginAs(SeleniumConfig.STUDENT_03, SeleniumConfig.demoPassword());
        waitForPath("/events");
        openPath("/events/" + pubId);
        wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.xpath("//*[contains(., 'Không tìm thấy') or contains(., 'không có quyền')]")));
        String sv3Text = driver.findElement(By.tagName("main")).getText();
        assertFalse(sv3Text.contains("Đăng ký giữ chỗ"), "SV khác lớp không được thấy nút đăng ký");
        assertFalse(sv3Text.contains("[QE51-UI] Class1 Only"), "SV khác lớp không được thấy tiêu đề sự kiện");
        saveEvidenceScreenshot("RBAC-UI-04_CrossClassStudent_404.png");

        // 2. sv001 opening DRAFT directly -> 404/no permission
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.STUDENT_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        openPath("/events/" + draftId);
        wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.xpath("//*[contains(., 'Không tìm thấy') or contains(., 'không có quyền')]")));
        assertFalse(driver.findElement(By.tagName("main")).getText().contains("[QE51-UI] Hidden Draft"));

        // 3. owner02 opening owner01's event directly -> 404/no permission, no edit/QR actions
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_02, SeleniumConfig.demoPassword());
        waitForPath("/events");
        openPath("/events/" + pubId);
        wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.xpath("//*[contains(., 'Không tìm thấy') or contains(., 'không có quyền')]")));
        String o2Text = driver.findElement(By.tagName("main")).getText();
        assertFalse(o2Text.contains("Chỉnh sửa"), "Owner khác không được thấy nút Chỉnh sửa");
        assertFalse(o2Text.contains("Màn hình chiếu QR"), "Owner khác không được thấy nút QR");
        saveEvidenceScreenshot("RBAC-UI-04_CrossOwner_404.png");

        // 4. User with must_change_password = true forced to /change-password on login and route jumps
        String mustChgLogin = "uiqe51mcp_" + UUID.randomUUID().toString().substring(0, 8);
        UUID mustChgId = DB.createTemporaryUser(
                mustChgLogin, SeleniumConfig.demoPassword(), "Must Change PW QE51",
                "4995" + String.format("%06d", Math.abs(mustChgLogin.hashCode()) % 1_000_000),
                UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID),
                List.of("STUDENT"), "ACTIVE"
        );
        trackUserForCleanup(mustChgId);
        DB.setMustChangePassword(mustChgId, true);

        clearBrowserStorage();
        loginPage.loginAs(mustChgLogin, SeleniumConfig.demoPassword());
        waitForPath("/change-password");
        openPath("/events");
        waitForPath("/change-password");
        openPath("/history");
        waitForPath("/change-password");
        saveEvidenceScreenshot("RBAC-UI-04_MustChangePassword_Guard.png");
    }
}
