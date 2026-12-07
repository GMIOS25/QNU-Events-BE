package SeleniumTest;

import SeleniumTest.config.BaseSeleniumTest;
import SeleniumTest.config.SeleniumConfig;
import SeleniumTest.config.SeleniumTestDataFactory;
import SeleniumTest.pages.HistoryPage;
import SeleniumTest.pages.LoginPage;
import SeleniumTest.pages.ReviewEvidencePage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Sprint 2 Selenium Full-Stack E2E: BCS Evidence Review Queue (/review — QE-43),
 * Secure Blob Image Preview (QE-162), Approve/Reject with mandatory reason,
 * and Student History Filters + KPI + MyEvidenceDialog (QE-153 / QE-162).
 */
@Tag("selenium")
@DisplayName("Sprint 2 Selenium UI - Ban cán sự Duyệt Minh chứng, Xem ảnh Bảo mật & Lịch sử Sinh viên")
class EvidenceReviewAndHistorySeleniumTest extends BaseSeleniumTest {

    @Test
    @DisplayName("S2-REV-01: BCS mở /review xem ảnh blob bảo mật, duyệt ACCEPTED (SV 1) & từ chối REJECTED hồ sơ Proxy (SV 2); SV đối chiếu /history & MyEvidenceDialog")
    void s2Rev01_bcsReviewApproveRejectBlobViewerAndStudentHistory() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo BCS assignment & hồ sơ minh chứng");

        UUID adminId = DB.findUserIdByLoginId(SeleniumConfig.ADMIN_01)
                .orElseThrow(() -> new IllegalStateException("Không tìm thấy admin01"));
        UUID classId = UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID);

        String bcsLogin = "uibcs_rev_" + UUID.randomUUID().toString().substring(0, 6);
        String sv1Login = "uisv_app_" + UUID.randomUUID().toString().substring(0, 6);
        String sv2Login = "uisv_rej_" + UUID.randomUUID().toString().substring(0, 6);

        UUID bcsUserId = DB.createTemporaryUser(
                bcsLogin, SeleniumConfig.demoPassword(), "BCS Duyệt Minh Chứng",
                SeleniumTestDataFactory.uniqueStudentCode(), classId,
                List.of("STUDENT", "CLASS_REPRESENTATIVE"), "ACTIVE"
        );
        UUID sv1Id = DB.createTemporaryUser(
                sv1Login, SeleniumConfig.demoPassword(), "SV Được Duyệt E2E",
                SeleniumTestDataFactory.uniqueStudentCode(), classId, "STUDENT", "ACTIVE"
        );
        UUID sv2Id = DB.createTemporaryUser(
                sv2Login, SeleniumConfig.demoPassword(), "SV Bị Từ Chối Proxy E2E",
                SeleniumTestDataFactory.uniqueStudentCode(), classId, "STUDENT", "ACTIVE"
        );
        trackUserForCleanup(bcsUserId);
        trackUserForCleanup(sv1Id);
        trackUserForCleanup(sv2Id);

        UUID bcsAssignId = DB.assignBcsClass(bcsUserId, classId, adminId);
        trackClassAssignmentForCleanup("BCS", bcsAssignId);

        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String eventTitle = SeleniumTestDataFactory.uniqueTitle("BCS Evidence Review E2E");
        String eventId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.evidenceActiveNowEventPayload(
                eventTitle, 30, List.of(SeleniumConfig.CLASS_K49CNTT1_ID)));

        apiRegisterStudent(apiLogin(sv1Login), eventId);
        apiRegisterStudent(apiLogin(sv2Login), eventId);

        // Seed 2 PENDING evidences with real JPEG stub files in APP_STORAGE_EVIDENCE_DIR
        String key1 = "sel_ev_" + UUID.randomUUID().toString().replace("-", "") + ".jpg";
        String key2 = "sel_ev_" + UUID.randomUUID().toString().replace("-", "") + ".jpg";
        int size1 = provisionEvidenceStubFile(key1);
        int size2 = provisionEvidenceStubFile(key2);

        DB.insertAttendanceAndEvidence(UUID.fromString(eventId), sv1Id, sv1Id, false,
                "EVIDENCE", "PENDING", null, null, key1, "image/jpeg", size1);
        DB.insertAttendanceAndEvidence(UUID.fromString(eventId), sv2Id, sv1Id, true,
                "PROXY_EVIDENCE", "PENDING", null, null, key2, "image/jpeg", size2);

        // 1. BCS logs in and opens /review
        LoginPage loginPage = new LoginPage(driver, wait);
        loginPage.loginAs(bcsLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");

        ReviewEvidencePage reviewPage = new ReviewEvidencePage(driver, wait).open();
        assertEquals("Duyệt minh chứng điểm danh", reviewPage.getHeading());
        reviewPage.selectEventFilterById(eventId);

        // Select SV 1 (self evidence) -> verify secure blob image -> Approve
        reviewPage.selectQueueItem("SV Được Duyệt E2E");
        assertTrue(reviewPage.waitForSecureBlobImageLoaded(),
                "SecureEvidenceImage trên /review phải tải blob: URL hợp lệ với naturalWidth > 0");
        reviewPage.approveSelected("Ảnh rõ nét, đúng địa điểm");
        assertTrue(reviewPage.waitForDecidedSummaryText().contains("ACCEPTED"));

        // Select SV 2 (proxy evidence) -> verify proxy banner + blob image -> empty reject blocked -> Reject with reason
        reviewPage.selectQueueItem("SV Bị Từ Chối Proxy E2E");
        assertTrue(reviewPage.isProxyReviewBannerVisible(), "Hồ sơ điểm danh hộ phải hiện banner Proxy");
        assertTrue(reviewPage.waitForSecureBlobImageLoaded());

        reviewPage.rejectSelected("   ");
        assertTrue(reviewPage.getRejectReasonErrorText().contains("Vui lòng nhập lý do từ chối"));

        String rejectReason = "Ảnh mờ không nhìn rõ khuôn mặt hai sinh viên";
        reviewPage.rejectSelected(rejectReason);
        assertTrue(reviewPage.waitForDecidedSummaryText().contains("REJECTED"));
        assertTrue(reviewPage.waitForDecidedSummaryText().contains(rejectReason));

        // 2. SV 1 verifies /history ACCEPTED filter, KPI (+10 đ), and MyEvidenceDialog blob viewer
        clearBrowserStorage();
        loginPage.loginAs(sv1Login, SeleniumConfig.demoPassword());
        waitForPath("/events");

        HistoryPage history1 = new HistoryPage(driver, wait).open();
        assertEquals("1", history1.getKpiValue("Đã đăng ký"));
        assertEquals("1", history1.getKpiValue("Đã điểm danh"));
        assertEquals("+10 đ", history1.getKpiValue("Điểm tích lũy"));
        history1.selectAttendanceStatusFilter("ACCEPTED");
        assertTrue(history1.getRowTextForEvent(eventTitle).contains("Minh chứng đã được duyệt"));

        history1.clickViewEvidenceForEvent(eventTitle);
        assertTrue(history1.waitForMyEvidenceDialogBlobImageLoaded(),
                "MyEvidenceDialog phải hiển thị ảnh minh chứng của SV qua API proxy bảo mật");
        history1.closeMyEvidenceDialog();

        // 3. SV 2 verifies /history REJECTED filter, KPI (+0 đ), rejection reason & MyEvidenceDialog
        clearBrowserStorage();
        loginPage.loginAs(sv2Login, SeleniumConfig.demoPassword());
        waitForPath("/events");

        HistoryPage history2 = new HistoryPage(driver, wait).open();
        assertEquals("1", history2.getKpiValue("Đã đăng ký"));
        assertEquals("0", history2.getKpiValue("Đã điểm danh"));
        assertEquals("+0 đ", history2.getKpiValue("Điểm tích lũy"));
        history2.selectAttendanceStatusFilter("REJECTED");
        String row2Text = history2.getRowTextForEvent(eventTitle);
        assertTrue(row2Text.contains("Minh chứng bị từ chối"));
        assertTrue(row2Text.contains(rejectReason));

        history2.clickViewEvidenceForEvent(eventTitle);
        assertTrue(history2.waitForMyEvidenceDialogBlobImageLoaded());
        assertTrue(history2.getMyEvidenceDialogText().contains(rejectReason));
        history2.closeMyEvidenceDialog();
    }
}
