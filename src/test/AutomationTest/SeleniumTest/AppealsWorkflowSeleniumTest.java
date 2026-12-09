package SeleniumTest;

import SeleniumTest.config.BaseSeleniumTest;
import SeleniumTest.config.SeleniumConfig;
import SeleniumTest.config.SeleniumTestDataFactory;
import SeleniumTest.pages.AppealsPage;
import SeleniumTest.pages.HistoryPage;
import SeleniumTest.pages.LoginPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Sprint 2 Selenium Full-Stack E2E: 2-Round Appeals Workflow (QE-156 / QE-159) —
 * Student Round 1 -> CVHT Reject (/advisor/appeals) -> Student Escalate Round 2 -> Owner Accept (/owner/appeals),
 * plus Direct NO_SHOW_WAIVER to Event Owner without Round 2 escalation.
 */
@Tag("selenium")
@DisplayName("Sprint 2 Selenium UI - Luồng Khiếu nại 2 Vòng (SV -> CVHT -> Phúc khảo Owner) & Miễn No-show")
class AppealsWorkflowSeleniumTest extends BaseSeleniumTest {

    @Test
    @DisplayName("S2-APP-01: Khiếu nại 2 vòng hoàn chỉnh (SV nộp Vòng 1 -> CVHT bác -> SV phúc khảo Vòng 2 -> Owner chấp nhận -> SV được ghi nhận ACCEPTED)")
    void s2App01_fullTwoRoundAppealFlowStudentCvhtEscalateOwner() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo SV, CVHT assignment & sự kiện đã kết thúc");

        UUID adminId = DB.findUserIdByLoginId(SeleniumConfig.ADMIN_01)
                .orElseThrow(() -> new IllegalStateException("Không tìm thấy admin01"));
        UUID classId = UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID);

        String studentLogin = "uiapp_sv_" + UUID.randomUUID().toString().substring(0, 6);
        String cvhtLogin = "uiapp_cv_" + UUID.randomUUID().toString().substring(0, 6);

        UUID studentId = DB.createTemporaryUser(
                studentLogin, SeleniumConfig.demoPassword(), "SV Khiếu Nại 2 Vòng",
                SeleniumTestDataFactory.uniqueStudentCode(), classId, "STUDENT", "ACTIVE"
        );
        UUID cvhtId = DB.createTemporaryUser(
                cvhtLogin, SeleniumConfig.demoPassword(), "CVHT Xử Lý Vòng 1",
                null, classId, "CVHT", "ACTIVE"
        );
        trackUserForCleanup(studentId);
        trackUserForCleanup(cvhtId);

        UUID advisorAssignId = DB.assignAdvisorClass(cvhtId, classId, adminId);
        trackClassAssignmentForCleanup("ADVISOR", advisorAssignId);

        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String eventTitle = SeleniumTestDataFactory.uniqueTitle("Two-Round Appeal E2E");
        String eventId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.pastEndedEventPayload(
                eventTitle, 30, List.of(SeleniumConfig.CLASS_K49CNTT1_ID)));
        DB.insertRegistration(UUID.fromString(eventId), studentId, "REGISTERED");

        LoginPage loginPage = new LoginPage(driver, wait);
        HistoryPage historyPage = new HistoryPage(driver, wait);
        AppealsPage appealsPage = new AppealsPage(driver, wait);

        // Step 1: Student submits Round 1 (ATTENDANCE_MISSING) from /history
        loginPage.loginAs(studentLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");
        historyPage.open();
        assertEquals("0", historyPage.getKpiValue("Đã điểm danh"));

        historyPage.clickAppealButtonForEvent(eventTitle);
        appealsPage.submitRound1Appeal("ATTENDANCE_MISSING",
                "Em có tham dự đầy đủ buổi hội thảo nhưng điện thoại bị lỗi mạng lúc quét QR.");
        appealsPage.closeStudentAppealModal();
        wait.until(d -> historyPage.getRowTextForEvent(eventTitle).contains("Khiếu nại vòng 1: đang xử lý"));

        // Step 2: CVHT reviews on /advisor/appeals and rejects Round 1 with mandatory note
        clearBrowserStorage();
        loginPage.loginAs(cvhtLogin, SeleniumConfig.demoPassword());
        waitForPath("/advisor/appeals");

        appealsPage.openAdvisorQueue();
        assertEquals("Khiếu nại vòng 1", appealsPage.getQueueHeading());
        appealsPage.openAppealInQueueByEventTitle(eventTitle);
        String cvhtRejectNote = "Cần đối chiếu danh sách ký tay từ Ban tổ chức để xác minh.";
        appealsPage.rejectAppealInPanel(cvhtRejectNote);
        assertTrue(appealsPage.getDecisionResultText().contains("Đã bác"));
        appealsPage.closeDecisionPanel();

        // Step 3: Student views Round 1 rejection in AppealTimeline and escalates Round 2
        clearBrowserStorage();
        loginPage.loginAs(studentLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");

        historyPage.open();
        historyPage.clickAppealButtonForEvent(eventTitle);
        appealsPage.waitForStudentAppealModal();
        assertTrue(appealsPage.getRound1DecisionText().contains("Bị bác"));
        assertTrue(appealsPage.getRound1DecisionText().contains(cvhtRejectNote));
        assertTrue(appealsPage.isEscalateWindowVisible(), "Đơn Vòng 1 bị CVHT bác phải mở cửa sổ phúc khảo Vòng 2");

        appealsPage.escalateRound2Appeal("Em xin gửi phúc khảo lên Ban tổ chức vì em có ký tên danh sách giấy tại bàn số 2.");
        appealsPage.closeStudentAppealModal();
        wait.until(d -> historyPage.getRowTextForEvent(eventTitle).contains("Khiếu nại vòng 2: đang xử lý"));

        // Step 4: Event Owner reviews Round 2 on /owner/appeals (sees parent R1 summary) and accepts
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");

        appealsPage.openOwnerQueue();
        assertEquals("Phúc khảo & xin miễn no-show", appealsPage.getQueueHeading());
        appealsPage.openAppealInQueueByEventTitle(eventTitle);
        String parentSummary = appealsPage.getParentSummaryText();
        assertTrue(parentSummary.contains(cvhtRejectNote), "Vòng 2 phải hiển thị kết luận bác Vòng 1 của CVHT");

        appealsPage.acceptAppealInPanel("Đã kiểm tra danh sách giấy, xác nhận sinh viên có tham dự.");
        assertTrue(appealsPage.getDecisionResultText().contains("Đã chấp nhận"));
        appealsPage.closeDecisionPanel();

        // Step 5: Student checks /history -> attendance updated to ACCEPTED & +5 đ
        clearBrowserStorage();
        loginPage.loginAs(studentLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");

        historyPage.open();
        assertEquals("1", historyPage.getKpiValue("Đã điểm danh"));
        assertEquals("+5 đ", historyPage.getKpiValue("Điểm tích lũy"));
        String finalRow = historyPage.getRowTextForEvent(eventTitle);
        assertTrue(finalRow.contains("Đã điểm danh"));
        assertTrue(finalRow.contains("Khiếu nại vòng 2: được chấp nhận"));
    }

    @Test
    @DisplayName("S2-APP-02: Đơn NO_SHOW_WAIVER chuyển thẳng tới Ban tổ chức (/owner/appeals) và không cho phúc khảo Vòng 2 khi bị bác")
    void s2App02_noShowWaiverDirectToOwnerAndNoEscalation() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL để tạo trạng thái đăng ký NO_SHOW");

        UUID classId = UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID);
        String studentLogin = "uinsw_sv_" + UUID.randomUUID().toString().substring(0, 6);
        UUID studentId = DB.createTemporaryUser(
                studentLogin, SeleniumConfig.demoPassword(), "SV Xin Miễn No-Show",
                SeleniumTestDataFactory.uniqueStudentCode(), classId, "STUDENT", "ACTIVE"
        );
        trackUserForCleanup(studentId);

        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String eventTitle = SeleniumTestDataFactory.uniqueTitle("NoShow Waiver Direct E2E");
        String eventId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.pastEndedEventPayload(
                eventTitle, 30, List.of(SeleniumConfig.CLASS_K49CNTT1_ID)));
        DB.insertRegistration(UUID.fromString(eventId), studentId, "NO_SHOW");
        DB.markEventNoShowProcessed(UUID.fromString(eventId), java.time.Instant.now().minus(30, java.time.temporal.ChronoUnit.MINUTES));

        LoginPage loginPage = new LoginPage(driver, wait);
        HistoryPage historyPage = new HistoryPage(driver, wait);
        AppealsPage appealsPage = new AppealsPage(driver, wait);

        // Student submits NO_SHOW_WAIVER
        loginPage.loginAs(studentLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");
        historyPage.open();
        historyPage.clickAppealButtonForEvent(eventTitle);
        appealsPage.submitRound1Appeal("NO_SHOW_WAIVER",
                "Em bị sốt đột xuất nhập viện sáng diễn ra sự kiện, xin Ban tổ chức miễn chế tài cấm đăng ký.");
        assertTrue(appealsPage.getStudentAppealModalText().contains("Ban tổ chức"));
        appealsPage.closeStudentAppealModal();

        // Event Owner sees NO_SHOW_WAIVER directly in /owner/appeals, sees waiver effect text, and rejects
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");

        appealsPage.openOwnerQueue();
        appealsPage.openAppealInQueueByEventTitle(eventTitle);
        assertTrue(appealsPage.getDecisionPanelText().contains("KHÔNG ghi nhận điểm danh"),
                "Panel duyệt NO_SHOW_WAIVER phải nêu rõ chỉ gỡ chế tài 7 ngày, không ghi nhận điểm danh");
        appealsPage.rejectAppealInPanel("Chưa kèm giấy xác nhận của cơ sở y tế.");
        assertTrue(appealsPage.getDecisionResultText().contains("Đã bác"));
        appealsPage.closeDecisionPanel();

        // Student reopens appeal modal -> R1 rejected & NO escalate option offered
        clearBrowserStorage();
        loginPage.loginAs(studentLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");

        historyPage.open();
        historyPage.clickAppealButtonForEvent(eventTitle);
        appealsPage.waitForStudentAppealModal();
        assertTrue(appealsPage.getRound1DecisionText().contains("Bị bác"));
        assertFalse(appealsPage.isEscalateWindowVisible(), "NO_SHOW_WAIVER không được phép phúc khảo Vòng 2");
        appealsPage.closeStudentAppealModal();
    }
}
