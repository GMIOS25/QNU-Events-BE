package SeleniumTest;

import SeleniumTest.config.BaseSeleniumTest;
import SeleniumTest.config.SeleniumConfig;
import SeleniumTest.config.SeleniumTestDataFactory;
import SeleniumTest.pages.AdminAssignmentsPage;
import SeleniumTest.pages.AdminImporterPage;
import SeleniumTest.pages.LoginPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.support.ui.ExpectedConditions;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Sprint 2 Selenium UI/E2E tests for Admin Class Assignments & Data Importer
 * (QE-103: /admin/assignments BCS/CVHT assign/filter/revoke;
 *  QE-104 & QE-62: /admin/imports Org Catalog & Student Importer Dry-Run -> Partial/Full Commit).
 * Strictly uses 100% synthetic zero-PII CSV fixtures and cleans up all created DB records on teardown.
 */
@DisplayName("Sprint 2 — Admin Class Assignments & Data Importer (Selenium UI)")
public class AdminAssignmentsAndImportSeleniumTest extends BaseSeleniumTest {

    @Test
    @DisplayName("S2-ADM-01: SYSTEM_ADMIN assigns, filters, and revokes both BCS and CVHT class assignments via /admin/assignments")
    void s2Adm01_adminAssignsFiltersAndRevokesBcsAndCvht() throws Exception {
        assumeTrue(DB.isAvailable(), "PostgreSQL JDBC must be reachable to create temporary assignees safely.");

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String bcsLogin = "sel_bcs_" + suffix;
        String cvhtLogin = "sel_cvht_" + suffix;

        UUID bcsUserId = DB.createTemporaryUser(
                bcsLogin,
                SeleniumConfig.demoPassword(),
                "Ban Cán Sự Kiểm Thử",
                SeleniumTestDataFactory.uniqueStudentCode(),
                UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID),
                List.of("STUDENT", "CLASS_REPRESENTATIVE"),
                "ACTIVE"
        );
        trackUserForCleanup(bcsUserId);

        UUID cvhtUserId = DB.createTemporaryUser(
                cvhtLogin,
                SeleniumConfig.demoPassword(),
                "Cố Vấn Kiểm Thử",
                null,
                null,
                List.of("CVHT"),
                "ACTIVE"
        );
        trackUserForCleanup(cvhtUserId);

        new LoginPage(driver, wait).open().loginAs(SeleniumConfig.ADMIN_01, SeleniumConfig.demoPassword());
        waitForPath("/admin/assignments");

        AdminAssignmentsPage page = new AdminAssignmentsPage(driver, wait).open();
        assertTrue(page.getHeading().contains("Phân công BCS / CVHT theo lớp"),
                "Expected Admin Assignments heading, got: " + page.getHeading());

        // 1. BCS Tab: Assign -> Filter -> Verify -> Revoke via ConfirmDialog -> Verify Gone
        page.selectBcsTab();
        page.assignUserToClass(bcsUserId.toString(), SeleniumConfig.CLASS_K49CNTT1_ID);
        page.filterByClassId(SeleniumConfig.CLASS_K49CNTT1_ID);
        page.waitForAssignmentRowVisible(bcsUserId.toString());
        assertTrue(page.hasAssignmentRowForUser(bcsUserId.toString()),
                "Assigned BCS user should appear under K49CNTT1 class filter");

        page.revokeAssignmentForUser(bcsUserId.toString());
        page.waitForAssignmentRowGone(bcsUserId.toString());
        assertFalse(page.hasAssignmentRowForUser(bcsUserId.toString()),
                "Revoked BCS assignment should disappear after confirming dialog");

        page.resetClassFilter();

        // 2. CVHT (ADVISOR) Tab: Assign -> Filter -> Verify -> Revoke via ConfirmDialog -> Verify Gone
        page.selectAdvisorTab();
        page.assignUserToClass(cvhtUserId.toString(), SeleniumConfig.CLASS_K49CNTT2_ID);
        page.filterByClassId(SeleniumConfig.CLASS_K49CNTT2_ID);
        page.waitForAssignmentRowVisible(cvhtUserId.toString());
        assertTrue(page.hasAssignmentRowForUser(cvhtUserId.toString()),
                "Assigned CVHT user should appear under K49CNTT2 class filter");

        page.revokeAssignmentForUser(cvhtUserId.toString());
        page.waitForAssignmentRowGone(cvhtUserId.toString());
        assertFalse(page.hasAssignmentRowForUser(cvhtUserId.toString()),
                "Revoked CVHT assignment should disappear after confirming dialog");
    }

    @Test
    @DisplayName("S2-ADM-02: SYSTEM_ADMIN downloads templates, runs Dry-Run + Commit for synthetic Department & partial Student CSV")
    void s2Adm02_adminImportsOrgCatalogDepartmentAndSyntheticStudents() throws Exception {
        new LoginPage(driver, wait).open().loginAs(SeleniumConfig.ADMIN_01, SeleniumConfig.demoPassword());
        waitForPath("/admin/assignments");

        AdminImporterPage importer = new AdminImporterPage(driver, wait).open();
        assertTrue(importer.getHeading().contains("Nhập dữ liệu hệ thống"),
                "Expected Admin Importer heading, got: " + importer.getHeading());

        // ---------------------------------------------------------------------
        // Part A: Organization Catalog Import Tab — Step 1 (Khoa / Đơn vị)
        // ---------------------------------------------------------------------
        importer.switchToCatalogsTab().selectCatalogStep("departments");

        // Trigger CSV template download and confirm success toast (no API error)
        importer.clickDownloadCsvTemplate();
        wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.xpath("//*[contains(text(), 'Đã tải tệp mẫu CSV')]")));

        String deptCode = SeleniumTestDataFactory.uniqueDeptCode();
        trackDeptCodeForCleanup(deptCode);

        String deptCsv = "DepartmentCode,DepartmentId,DepartmentName,Parent,ParentID\n"
                + deptCode + ",,[" + deptCode + "] Khoa Kiểm Thử Tự Động,,\n";
        Path deptFile = createTempUploadFile("sel-dept-", ".csv", deptCsv.getBytes(StandardCharsets.UTF_8));

        importer.selectCatalogFile(deptFile);
        importer.clickDryRunPreview();

        String deptDryBanner = importer.getModeBannerText();
        assertTrue(deptDryBanner.contains("Xem trước"),
                "Department dry-run banner should show Xem trước, got: " + deptDryBanner);
        assertTrue(importer.getMetricTotalRowsText().contains("1"),
                "Department dry-run should count 1 total row");
        assertTrue(importer.getMetricCreatedText().contains("1"),
                "Department dry-run should predict 1 created record");
        assertTrue(importer.getMetricIssuesText().contains("0 / 0"),
                "Synthetic department CSV should have 0 errors and 0 warnings");

        // Clean Org Catalog preview (0 errors, allowHierarchyChange=false) commits directly without dialog
        importer.clickConfirmCommit(false);
        wait.until(d -> importer.getModeBannerText().contains("Đã lưu DB"));
        assertTrue(importer.getMetricCreatedText().contains("1"),
                "Committed synthetic department should report 1 created row");

        // ---------------------------------------------------------------------
        // Part B: Student Profile Import Tab — Synthetic 0-PII 2-row CSV (1 valid + 1 malformed MSSV)
        // ---------------------------------------------------------------------
        importer.switchToStudentsTab();

        // Trigger Student CSV template download and verify success toast
        importer.clickDownloadCsvTemplate();
        wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.xpath("//*[contains(text(), 'nhập hồ sơ sinh viên')]")));

        String validStudentCode = SeleniumTestDataFactory.uniqueStudentCode();
        trackStudentCodeForCleanup(validStudentCode);
        String invalidStudentCode = "499900009A";

        String studentCsv = "StudentID,StudentName,ClassId,ClassStudentName,Email,IDCard,StudyStatusID\n"
                + validStudentCode + ",Nguyễn Văn Kiểm Thử," + SeleniumConfig.CLASS_K49CNTT1_ID
                + ",K49CNTT1,sv." + validStudentCode + "@example.edu,052999123456,1\n"
                + invalidStudentCode + ",Lê Văn Sai Mã," + SeleniumConfig.CLASS_K49CNTT1_ID
                + ",K49CNTT1,saima." + validStudentCode + "@example.edu,052999123457,1\n";
        Path studentFile = createTempUploadFile("sel-student-", ".csv", studentCsv.getBytes(StandardCharsets.UTF_8));

        importer.selectStudentFile(studentFile);
        importer.clickDryRunPreview();

        wait.until(d -> importer.getModeBannerText().contains("Xem trước"));
        assertTrue(importer.getMetricTotalRowsText().contains("2"),
                "Student dry-run should count 2 total rows");
        assertTrue(importer.getMetricCreatedText().contains("1"),
                "Student dry-run should predict 1 valid created student");
        assertTrue(importer.getMetricIssuesText().contains("1 lỗi"),
                "Student dry-run should detect 1 error row, got: " + importer.getMetricIssuesText());

        // Filter Error issues & search malformed StudentID to confirm ROW_INVALID_STUDENT_ID_FORMAT
        importer.clickIssueFilterButton("Lỗi");
        importer.searchIssues(invalidStudentCode);
        String issuesText = importer.getIssuesTableText();
        assertTrue(issuesText.contains("ROW_INVALID_STUDENT_ID_FORMAT") && issuesText.contains(invalidStudentCode),
                "Issue table should surface ROW_INVALID_STUDENT_ID_FORMAT for malformed StudentID, got: " + issuesText);

        // Commit Partial Import: StudentImportTab always requires ConfirmDialog ('Tiếp tục nhập')
        importer.clickConfirmCommit(true);
        wait.until(d -> importer.getModeBannerText().contains("Đã lưu một phần"));

        assertTrue(importer.getMetricCreatedText().contains("1"),
                "Partial student commit should persist the 1 valid synthetic student");
        assertTrue(importer.isPostCommitSecurityNoticeVisible(),
                "Post-commit R7 / No Silent Overwrite security notice must be displayed");

        if (DB.isAvailable()) {
            assertTrue(DB.findUserIdByStudentCode(validStudentCode).isPresent(),
                    "Imported synthetic student should exist in app_user before teardown cleans it up");
        }
    }
}
