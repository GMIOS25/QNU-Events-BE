package SeleniumTest;

import SeleniumTest.config.BaseSeleniumTest;
import SeleniumTest.config.SeleniumConfig;
import SeleniumTest.config.SeleniumTestDataFactory;
import SeleniumTest.pages.AppealsPage;
import SeleniumTest.pages.EventDetailPage;
import SeleniumTest.pages.EventFormPage;
import SeleniumTest.pages.EventQrPage;
import SeleniumTest.pages.HistoryPage;
import SeleniumTest.pages.LoginPage;
import SeleniumTest.pages.ReviewEvidencePage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedConditions;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * QE-51 (NFR-QUAL-009):
 * Sprint 1-3 Full-Stack Selenium UI E2E Acceptance Suite covering:
 * - E2E-UI-01: Create/Publish -> Register -> QR Check-in -> Evidence Upload -> BCS Reject (Blob Viewer)
 *              -> 2-Round Appeal (CVHT Reject -> Owner Accept) -> /history -> Participants Monitor
 *              -> Real CSV Download (UTF-8 BOM, 15 headers) -> Admin /admin/exports Real XLSX Download.
 * - E2E-UI-02: No-show Restriction ACTIVE banner -> blocked register (STUDENT_PENALIZED) -> NO_SHOW_WAIVER
 *              -> PAUSED banner -> Owner reject -> Owner /owner/restrictions manual lift -> register OK.
 * - E2E-UI-03: /calendar Week & Month across STUDENT, CVHT, EVENT_OWNER (incl. DRAFT & CANCELLED reason).
 * - E2E-UI-04: Offline QR Queue (CDP offline) -> QueueBar & EventOfflineQueuePanel -> Reconnect Sync -> ACCEPTED.
 * - E2E-UI-05: /admin/users Reset Link -> /set-password -> Login new pw -> /admin/audit-logs detail drawer.
 */
@Tag("selenium")
@DisplayName("Sprint 1-3 Full-Stack Selenium E2E - Nghiệm thu toàn luồng QE-51")
class Sprint1To3FullLifecycleSeleniumTest extends BaseSeleniumTest {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter LOCAL_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm").withZone(VN_ZONE);
    private static final Pattern EVENT_DETAIL_URL = Pattern.compile(".*/events/([0-9a-fA-F-]{36})$");
    private static final List<String> EXPECTED_EXPORT_HEADERS = List.of(
            "STT",
            "Mã sự kiện",
            "Tên sự kiện",
            "Loại hoạt động",
            "MSSV",
            "Họ và tên",
            "Mã lớp",
            "Tên lớp",
            "Khoa",
            "Trạng thái đăng ký",
            "Thời gian đăng ký (GMT+7)",
            "Trạng thái điểm danh",
            "Phương thức điểm danh",
            "Thời gian điểm danh (GMT+7)",
            "Điểm hoạt động"
    );

    private void saveEvidenceScreenshot(String fileName) {
        String configuredDir = System.getProperty("e2e.evidence.dir");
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

    private Path waitForDownloadedFile(Path downloadDir, String extension) {
        return wait.until(d -> {
            try (Stream<Path> stream = Files.list(downloadDir)) {
                return stream
                        .filter(Files::isRegularFile)
                        .filter(p -> {
                            String name = p.getFileName().toString().toLowerCase();
                            return name.endsWith(extension.toLowerCase())
                                    && !name.endsWith(".crdownload")
                                    && !name.endsWith(".tmp");
                        })
                        .findFirst()
                        .orElse(null);
            } catch (Exception ex) {
                return null;
            }
        });
    }

    private void scrollIntoView(WebElement el) {
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", el);
    }

    private void clearAndType(WebElement el, String value) {
        scrollIntoView(el);
        el.click();
        el.sendKeys(Keys.chord(Keys.CONTROL, "a"));
        el.sendKeys(Keys.BACK_SPACE);
        if (value != null && !value.isEmpty()) {
            el.sendKeys(value);
        }
    }

    @Test
    @DisplayName("E2E-UI-01: Toàn luồng Tạo/Công bố → QR & Minh chứng → Duyệt BCS (Blob) → Khiếu nại 2 vòng → Participants Monitor → Tải CSV/XLSX thật")
    void e2eUi01_fullLifecycle_createRegisterCheckInEvidenceReviewAppealAndExport() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL cho bộ kiểm thử E2E QE-51");

        UUID adminId = DB.findUserIdByLoginId(SeleniumConfig.ADMIN_01)
                .orElseThrow(() -> new IllegalStateException("Không tìm thấy admin01"));
        UUID classId = UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID);
        String tag = UUID.randomUUID().toString().substring(0, 6);

        String sv1Login = "e2eui1_sv1_" + tag;
        String sv2Login = "e2eui1_sv2_" + tag;
        String bcsLogin = "e2eui1_bcs_" + tag;
        String cvhtLogin = "e2eui1_cv_" + tag;
        String sv1Code = SeleniumTestDataFactory.uniqueStudentCode();
        String sv2Code = SeleniumTestDataFactory.uniqueStudentCode();

        UUID sv1Id = DB.createTemporaryUser(sv1Login, SeleniumConfig.demoPassword(), "SV Mot E2E",
                sv1Code, classId, "STUDENT", "ACTIVE");
        UUID sv2Id = DB.createTemporaryUser(sv2Login, SeleniumConfig.demoPassword(), "SV Hai E2E",
                sv2Code, classId, "STUDENT", "ACTIVE");
        UUID bcsId = DB.createTemporaryUser(bcsLogin, SeleniumConfig.demoPassword(), "BCS Duyet E2E",
                null, classId, "CLASS_REPRESENTATIVE", "ACTIVE");
        UUID cvhtId = DB.createTemporaryUser(cvhtLogin, SeleniumConfig.demoPassword(), "CVHT Duyet E2E",
                null, classId, "CVHT", "ACTIVE");
        trackUserForCleanup(sv1Id);
        trackUserForCleanup(sv2Id);
        trackUserForCleanup(bcsId);
        trackUserForCleanup(cvhtId);
        trackClassAssignmentForCleanup("BCS", DB.assignBcsClass(bcsId, classId, adminId));
        trackClassAssignmentForCleanup("ADVISOR", DB.assignAdvisorClass(cvhtId, classId, adminId));

        LoginPage loginPage = new LoginPage(driver, wait);
        EventFormPage formPage = new EventFormPage(driver, wait);
        EventDetailPage detailPage = new EventDetailPage(driver, wait);
        ReviewEvidencePage reviewPage = new ReviewEvidencePage(driver, wait);
        HistoryPage historyPage = new HistoryPage(driver, wait);
        AppealsPage appealsPage = new AppealsPage(driver, wait);
        EventQrPage qrPage = new EventQrPage(driver, wait);

        // 1. Owner creates and publishes DYNAMIC_QR event via UI
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");

        Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        String eventTitle = SeleniumTestDataFactory.uniqueTitle("[QE51-UI] Full Lifecycle");
        formPage.openCreate()
                .setTitle(eventTitle)
                .setDescription("Sự kiện kiểm thử E2E toàn luồng Sprint 1-3 trên trình duyệt thật.")
                .setLocation("Hội trường A - ĐH Quy Nhơn")
                .setStartAt(LOCAL_DT.format(now.minus(10, ChronoUnit.MINUTES)))
                .setEndAt(LOCAL_DT.format(now.plus(2, ChronoUnit.HOURS)))
                .setRegistrationDeadline(LOCAL_DT.format(now.plus(1, ChronoUnit.HOURS)))
                .setAttendanceOpenAt(LOCAL_DT.format(now.minus(10, ChronoUnit.MINUTES)))
                .setAttendanceCloseAt(LOCAL_DT.format(now.plus(2, ChronoUnit.HOURS)))
                .selectAttendanceMethod("DYNAMIC_QR")
                .setAllowOfflineSync(true)
                .setQuotaTotal(10)
                .setActivityType("Hội thảo khoa học")
                .setActivityPoints(10)
                .toggleClassByCode("K49CNTT1");
        formPage.clickSubmit();

        wait.until(d -> EVENT_DETAIL_URL.matcher(d.getCurrentUrl()).matches());
        Matcher matcher = EVENT_DETAIL_URL.matcher(driver.getCurrentUrl());
        assertTrue(matcher.matches());
        String eventId = matcher.group(1);
        trackEventForCleanup(eventId);

        detailPage.waitUntilReady();
        detailPage.clickPreviewAndPublish();
        detailPage.waitForPreviewModalText();
        detailPage.toggleConfirmPublishCheckbox();
        detailPage.clickConfirmPublish();
        wait.until(d -> detailPage.isOpenQrScreenButtonVisible());
        saveEvidenceScreenshot("E2E-UI-01_EventCreatedPublished.png");

        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);

        // 2. SV1 registers and checks in with live QR token via UI
        clearBrowserStorage();
        loginPage.loginAs(sv1Login, SeleniumConfig.demoPassword());
        waitForPath("/events");
        detailPage.open(eventId);
        detailPage.clickRegisterButton();
        detailPage.waitForRegisteredSuccess();

        String qrToken = apiFetchQrToken(ownerToken, eventId);
        detailPage.submitManualQrToken(qrToken);
        detailPage.waitForCheckInSuccess();
        saveEvidenceScreenshot("E2E-UI-02_StudentQrCheckInAccepted.png");

        // 3. SV2 registers and uploads synthetic PNG evidence via UI
        clearBrowserStorage();
        loginPage.loginAs(sv2Login, SeleniumConfig.demoPassword());
        waitForPath("/events");
        detailPage.open(eventId);
        detailPage.clickRegisterButton();
        detailPage.waitForRegisteredSuccess();

        Path pngFile = createTempUploadFile("qe51-evi-", ".png", SeleniumTestDataFactory.createValidPngBytes(64, 64));
        detailPage.uploadEvidenceFile(pngFile);
        detailPage.waitForEvidencePendingCardText();

        // 4. BCS opens /review, verifies secure blob image viewer, and rejects SV2 evidence
        clearBrowserStorage();
        loginPage.loginAs(bcsLogin, SeleniumConfig.demoPassword());
        waitForPath("/review");
        reviewPage.open()
                .selectEventFilterById(eventId)
                .selectQueueItem(sv2Code);
        assertTrue(reviewPage.waitForSecureBlobImageLoaded(), "Ảnh minh chứng bảo mật phải tải qua blob:");
        reviewPage.rejectSelected("Ảnh minh chứng bị mờ, không thấy rõ thẻ sinh viên.");
        assertTrue(reviewPage.waitForDecidedSummaryText().contains("REJECTED")
                || reviewPage.waitForDecidedSummaryText().contains("Từ chối"));
        saveEvidenceScreenshot("E2E-UI-03_BcsReviewSecureBlobAndReject.png");

        // 5. Shift event times into the past so Round 1 appeal is open
        DB.updateEventTimes(
                UUID.fromString(eventId),
                now.minus(4, ChronoUnit.HOURS),
                now.minus(2, ChronoUnit.HOURS),
                now.minus(5, ChronoUnit.HOURS),
                now.minus(4, ChronoUnit.HOURS),
                now.minus(2, ChronoUnit.HOURS)
        );

        // 6. SV2 opens /history and submits Round 1 EVIDENCE_REJECTED appeal
        clearBrowserStorage();
        loginPage.loginAs(sv2Login, SeleniumConfig.demoPassword());
        waitForPath("/events");
        historyPage.open();
        historyPage.clickAppealButtonForEvent(eventTitle);
        appealsPage.submitRound1Appeal("EVIDENCE_REJECTED",
                "Em đã chụp ảnh ngay tại hội trường, kính mong thầy cô xem xét đối chiếu.");
        saveEvidenceScreenshot("E2E-UI-04_StudentRound1AppealTimeline.png");
        appealsPage.closeStudentAppealModal();

        // 7. CVHT rejects Round 1 on /advisor/appeals
        clearBrowserStorage();
        loginPage.loginAs(cvhtLogin, SeleniumConfig.demoPassword());
        waitForPath("/advisor/appeals");
        appealsPage.openAdvisorQueue();
        appealsPage.openAppealInQueueByEventTitle(eventTitle);
        String cvhtNote = "Chưa đủ căn cứ đối chiếu tại lớp, đề nghị BTC kiểm tra danh sách gốc.";
        appealsPage.rejectAppealInPanel(cvhtNote);
        assertTrue(appealsPage.getDecisionResultText().contains("Đã bác"));
        appealsPage.closeDecisionPanel();

        // 8. SV2 escalates to Round 2
        clearBrowserStorage();
        loginPage.loginAs(sv2Login, SeleniumConfig.demoPassword());
        waitForPath("/events");
        historyPage.open();
        historyPage.clickAppealButtonForEvent(eventTitle);
        appealsPage.waitForStudentAppealModal();
        assertTrue(appealsPage.isEscalateWindowVisible(), "Đơn bị CVHT bác phải mở nút phúc khảo Vòng 2");
        appealsPage.escalateRound2Appeal("Em có ký danh sách tham dự ở bàn lễ tân, kính đề nghị BTC xác minh.");
        appealsPage.closeStudentAppealModal();

        // 9. Owner accepts Round 2 on /owner/appeals
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        appealsPage.openOwnerQueue();
        appealsPage.openAppealInQueueByEventTitle(eventTitle);
        assertTrue(appealsPage.getParentSummaryText().contains(cvhtNote));
        appealsPage.acceptAppealInPanel("Đã kiểm tra danh sách gốc tại bàn lễ tân.");
        assertTrue(appealsPage.getDecisionResultText().contains("Đã chấp nhận"));
        appealsPage.closeDecisionPanel();

        // 10. SV2 sees ACCEPTED attendance and +10 points in /history
        clearBrowserStorage();
        loginPage.loginAs(sv2Login, SeleniumConfig.demoPassword());
        waitForPath("/events");
        historyPage.open();
        assertEquals("1", historyPage.getKpiValue("Đã điểm danh"));
        assertEquals("+10 đ", historyPage.getKpiValue("Điểm tích lũy"));
        String sv2HistoryRow = historyPage.getRowTextForEvent(eventTitle);
        assertTrue(sv2HistoryRow.contains("Đã điểm danh"));
        assertTrue(sv2HistoryRow.contains("Khiếu nại vòng 2: được chấp nhận"));

        // 11. Owner opens /events/:id/qr, opens Participants Monitor, and downloads REAL CSV via CDP
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        Path csvDownloadDir = configureTempDownloadDirectory();
        qrPage.open(eventId);
        WebElement toggleRosterBtn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//button[contains(normalize-space(.), 'Theo dõi người tham gia')]")));
        toggleRosterBtn.click();
        wait.until(d -> d.getPageSource().contains(sv1Code) && d.getPageSource().contains(sv2Code));
        saveEvidenceScreenshot("E2E-UI-05_OwnerParticipantsMonitor.png");

        WebElement openExportBtn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//aside//button[contains(normalize-space(.), 'Xuất báo cáo')]")));
        openExportBtn.click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(By.cssSelector("div[role='dialog']")));
        WebElement downloadBtn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//div[@role='dialog']//button[contains(normalize-space(.), 'Tải xuống báo cáo')]")));
        downloadBtn.click();
        Path csvFile = waitForDownloadedFile(csvDownloadDir, ".csv");
        wait.until(d -> d.findElement(By.cssSelector("div[role='dialog']")).getText().contains("Đã xuất"));
        saveEvidenceScreenshot("E2E-UI-06_OwnerExportModalCsvSuccess.png");

        byte[] csvBytes = Files.readAllBytes(csvFile);
        assertTrue(csvBytes.length >= 3, "CSV file must not be empty");
        assertEquals((byte) 0xEF, csvBytes[0], "CSV must start with UTF-8 BOM byte 0");
        assertEquals((byte) 0xBB, csvBytes[1], "CSV must start with UTF-8 BOM byte 1");
        assertEquals((byte) 0xBF, csvBytes[2], "CSV must start with UTF-8 BOM byte 2");
        String csvText = new String(csvBytes, 3, csvBytes.length - 3, StandardCharsets.UTF_8);
        String[] csvLines = csvText.split("\\r?\\n");
        assertTrue(csvLines.length >= 3, "CSV must contain header + 2 ACCEPTED rows");
        assertEquals(EXPECTED_EXPORT_HEADERS, Arrays.asList(csvLines[0].split(",")));
        long acceptedRows = Arrays.stream(csvLines).skip(1).filter(line -> line.contains("ACCEPTED")).count();
        assertEquals(2, acceptedRows, "Both SV1 (QR) and SV2 (Appeal R2) must appear as ACCEPTED in CSV");

        // 12. Admin opens /admin/exports, searches event, downloads REAL XLSX via CDP
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.ADMIN_01, SeleniumConfig.demoPassword());
        waitForPath("/admin/assignments");
        Path xlsxDownloadDir = configureTempDownloadDirectory();
        openPath("/admin/exports");
        WebElement searchInput = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("main input[type='search']")));
        clearAndType(searchInput, eventTitle);
        WebElement exportCardBtn = wait.until(ExpectedConditions.elementToBeClickable(
                By.cssSelector("main button[aria-label='Xuất điểm danh: " + eventTitle + "']")));
        exportCardBtn.click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(By.cssSelector("div[role='dialog']")));
        WebElement xlsxRadio = wait.until(ExpectedConditions.presenceOfElementLocated(
                By.cssSelector("div[role='dialog'] input[type='radio'][value='xlsx']")));
        scrollIntoView(xlsxRadio);
        xlsxRadio.click();
        WebElement adminDownloadBtn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//div[@role='dialog']//button[contains(normalize-space(.), 'Tải xuống báo cáo')]")));
        adminDownloadBtn.click();
        Path xlsxFile = waitForDownloadedFile(xlsxDownloadDir, ".xlsx");
        wait.until(d -> d.findElement(By.cssSelector("div[role='dialog']")).getText().contains("Đã xuất"));
        saveEvidenceScreenshot("E2E-UI-07_AdminExportsXlsxSuccess.png");

        byte[] xlsxBytes = Files.readAllBytes(xlsxFile);
        assertTrue(xlsxBytes.length > 4, "XLSX file must not be empty");
        assertEquals(0x50, xlsxBytes[0] & 0xFF, "XLSX must start with ZIP magic P");
        assertEquals(0x4B, xlsxBytes[1] & 0xFF, "XLSX must start with ZIP magic K");
        assertEquals(0x03, xlsxBytes[2] & 0xFF, "XLSX must start with ZIP magic 0x03");
        assertEquals(0x04, xlsxBytes[3] & 0xFF, "XLSX must start with ZIP magic 0x04");
    }

    @Test
    @DisplayName("E2E-UI-02: Banner chế tài No-show ACTIVE → chặn đăng ký → NO_SHOW_WAIVER (PAUSED) → Owner bác → Owner gỡ thủ công → đăng ký lại OK")
    void e2eUi02_noShowRestrictionBannerBlockedRegisterWaiverAndOwnerLift() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL cho kiểm thử chế tài No-show");

        UUID classId = UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID);
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String svLogin = "e2eui2_sv_" + tag;
        UUID svId = DB.createTemporaryUser(svLogin, SeleniumConfig.demoPassword(), "SV Che Tai E2E",
                SeleniumTestDataFactory.uniqueStudentCode(), classId, "STUDENT", "ACTIVE");
        trackUserForCleanup(svId);

        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String sourceTitle = SeleniumTestDataFactory.uniqueTitle("[QE51-UI] NoShow Source");
        String sourceEventId = apiCreateAndPublishEvent(ownerToken,
                SeleniumTestDataFactory.pastEndedEventPayload(sourceTitle, 20, List.of(SeleniumConfig.CLASS_K49CNTT1_ID)));
        DB.insertRegistration(UUID.fromString(sourceEventId), svId, "NO_SHOW");
        DB.markEventNoShowProcessed(UUID.fromString(sourceEventId), Instant.now().minus(30, ChronoUnit.MINUTES));
        UUID restrictionId = DB.insertStudentRestriction(svId, UUID.fromString(sourceEventId),
                Instant.now().plus(7, ChronoUnit.DAYS));

        String futureTitle = SeleniumTestDataFactory.uniqueTitle("[QE51-UI] Future Blocked");
        String futureEventId = apiCreateAndPublishEvent(ownerToken,
                SeleniumTestDataFactory.futureOver24hEventPayload(futureTitle, 20, List.of(SeleniumConfig.CLASS_K49CNTT1_ID)));

        LoginPage loginPage = new LoginPage(driver, wait);
        EventDetailPage detailPage = new EventDetailPage(driver, wait);
        HistoryPage historyPage = new HistoryPage(driver, wait);
        AppealsPage appealsPage = new AppealsPage(driver, wait);

        // 1. SV sees ACTIVE banner and countdown, blocked when registering future event
        loginPage.loginAs(svLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");
        WebElement activeBanner = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("[data-testid='student-restriction-banner']")));
        assertTrue(activeBanner.getText().contains(restrictionId.toString()));
        assertTrue(driver.findElement(By.cssSelector("[data-testid='restriction-countdown']")).isDisplayed());

        detailPage.open(futureEventId);
        detailPage.clickRegisterButton();
        wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("[data-testid='penalized-details-strip']")));
        assertTrue(detailPage.getErrorBannerText().contains("hạn chế")
                || detailPage.getMainText().contains(restrictionId.toString()));
        saveEvidenceScreenshot("E2E-UI-08_StudentRestrictionBlockedRegister.png");

        // 2. SV submits NO_SHOW_WAIVER from /history -> PAUSED banner
        historyPage.open();
        historyPage.clickAppealButtonForEvent(sourceTitle);
        appealsPage.submitRound1Appeal("NO_SHOW_WAIVER",
                "Em nhập viện đột xuất, kính đề nghị Ban tổ chức miễn phạt đăng ký.");
        appealsPage.closeStudentAppealModal();

        openPath("/events");
        WebElement pausedBanner = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("[data-testid='student-restriction-paused-banner']")));
        assertTrue(pausedBanner.isDisplayed());
        saveEvidenceScreenshot("E2E-UI-09_StudentRestrictionPausedBanner.png");

        // 3. Owner rejects waiver
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        appealsPage.openOwnerQueue();
        appealsPage.openAppealInQueueByEventTitle(sourceTitle);
        appealsPage.rejectAppealInPanel("Chưa kèm giấy xác nhận y tế hợp lệ.");
        appealsPage.closeDecisionPanel();

        // 4. Owner lifts restriction manually on /owner/restrictions
        openPath("/owner/restrictions");
        WebElement idInput = wait.until(ExpectedConditions.visibilityOfElementLocated(By.id("restriction-id")));
        clearAndType(idInput, restrictionId.toString());
        WebElement reasonInput = wait.until(ExpectedConditions.visibilityOfElementLocated(By.id("restriction-lift-reason")));
        clearAndType(reasonInput, "Sinh viên đã bổ sung giấy xác nhận trực tiếp cho BTC.");
        wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//main//button[@type='submit'][contains(normalize-space(.), 'Gỡ chế tài')]"))).click();
        wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//div[@role='dialog']//button[normalize-space(.)='Xác nhận gỡ']"))).click();
        WebElement successCard = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("[data-testid='lift-success-card']")));
        assertTrue(successCard.getText().contains(restrictionId.toString()));
        saveEvidenceScreenshot("E2E-UI-10_OwnerRestrictionLiftSuccess.png");
        assertEquals("LIFTED", DB.getRestrictionStatus(restrictionId));

        // 5. SV registers future event successfully
        clearBrowserStorage();
        loginPage.loginAs(svLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");
        assertTrue(driver.findElements(By.cssSelector("[data-testid='student-restriction-banner']")).isEmpty());
        detailPage.open(futureEventId);
        detailPage.clickRegisterButton();
        detailPage.waitForRegisteredSuccess();
    }

    @Test
    @DisplayName("E2E-UI-03: Lịch sự kiện (/calendar) chế độ Tuần/Tháng cho đủ 3 góc nhìn STUDENT, CVHT, EVENT_OWNER")
    void e2eUi03_calendarWeekMonthAcrossThreeRoles() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL cho kiểm thử lịch sự kiện");

        UUID adminId = DB.findUserIdByLoginId(SeleniumConfig.ADMIN_01)
                .orElseThrow(() -> new IllegalStateException("Không tìm thấy admin01"));
        UUID classId = UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID);
        String tag = UUID.randomUUID().toString().substring(0, 6);

        String svLogin = "e2eui3_sv_" + tag;
        String cvhtLogin = "e2eui3_cv_" + tag;
        UUID svId = DB.createTemporaryUser(svLogin, SeleniumConfig.demoPassword(), "SV Lich E2E",
                SeleniumTestDataFactory.uniqueStudentCode(), classId, "STUDENT", "ACTIVE");
        UUID cvhtId = DB.createTemporaryUser(cvhtLogin, SeleniumConfig.demoPassword(), "CVHT Lich E2E",
                null, classId, "CVHT", "ACTIVE");
        trackUserForCleanup(svId);
        trackUserForCleanup(cvhtId);
        trackClassAssignmentForCleanup("ADVISOR", DB.assignAdvisorClass(cvhtId, classId, adminId));

        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);

        String pubTitle = SeleniumTestDataFactory.uniqueTitle("[QE51-CAL] Published");
        String pubId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.buildEventPayload(
                pubTitle, "Mô tả lịch", "Hội trường A",
                now.plus(1, ChronoUnit.HOURS), now.plus(3, ChronoUnit.HOURS),
                now.plus(30, ChronoUnit.MINUTES), now.plus(45, ChronoUnit.MINUTES), now.plus(3, ChronoUnit.HOURS),
                "DYNAMIC_QR", 20, List.of(SeleniumConfig.CLASS_K49CNTT1_ID), "Hội thảo khoa học", 5
        ));
        DB.insertRegistration(UUID.fromString(pubId), svId, "REGISTERED");

        String draftTitle = SeleniumTestDataFactory.uniqueTitle("[QE51-CAL] Draft");
        apiCreateDraftEvent(ownerToken, SeleniumTestDataFactory.buildEventPayload(
                draftTitle, "Mô tả nháp", "Phòng B101",
                now.plus(2, ChronoUnit.HOURS), now.plus(4, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.HOURS), now.plus(2, ChronoUnit.HOURS), now.plus(4, ChronoUnit.HOURS),
                "DYNAMIC_QR", 20, List.of(SeleniumConfig.CLASS_K49CNTT1_ID), "Workshop", 5
        ));

        String cancelTitle = SeleniumTestDataFactory.uniqueTitle("[QE51-CAL] Cancelled");
        String cancelReason = "Thay đổi lịch hội trường đột xuất";
        String cancelId = apiCreateAndPublishEvent(ownerToken, SeleniumTestDataFactory.buildEventPayload(
                cancelTitle, "Mô tả hủy", "Hội trường C",
                now.plus(3, ChronoUnit.HOURS), now.plus(5, ChronoUnit.HOURS),
                now.plus(2, ChronoUnit.HOURS), now.plus(3, ChronoUnit.HOURS), now.plus(5, ChronoUnit.HOURS),
                "DYNAMIC_QR", 20, List.of(SeleniumConfig.CLASS_K49CNTT1_ID), "Workshop", 5
        ));
        apiCancelEvent(ownerToken, cancelId, cancelReason);

        LoginPage loginPage = new LoginPage(driver, wait);

        // STUDENT
        loginPage.loginAs(svLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");
        openPath("/calendar");
        wait.until(d -> d.findElement(By.tagName("main")).getText().contains(pubTitle));
        String svWeekText = driver.findElement(By.tagName("main")).getText();
        assertFalse(svWeekText.contains(draftTitle), "SV không được thấy sự kiện DRAFT trên /calendar");
        driver.findElement(By.xpath("//div[@aria-label='Kiểu lịch']//button[normalize-space(.)='Tháng']")).click();
        wait.until(d -> d.findElement(By.tagName("main")).getText().contains(pubTitle));

        // CVHT
        clearBrowserStorage();
        loginPage.loginAs(cvhtLogin, SeleniumConfig.demoPassword());
        waitForPath("/advisor/appeals");
        openPath("/calendar");
        wait.until(d -> d.findElement(By.tagName("main")).getText().contains(pubTitle));
        assertTrue(driver.findElement(By.tagName("main")).getText().contains("Cố vấn học tập chưa mở được trang chi tiết"));
        driver.findElement(By.xpath("//div[@aria-label='Kiểu lịch']//button[normalize-space(.)='Tháng']")).click();
        wait.until(d -> d.findElement(By.tagName("main")).getText().contains(pubTitle));

        // EVENT_OWNER
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.OWNER_01, SeleniumConfig.demoPassword());
        waitForPath("/events");
        openPath("/calendar");
        wait.until(d -> {
            String t = d.findElement(By.tagName("main")).getText();
            return t.contains(pubTitle) && t.contains(draftTitle) && t.contains(cancelTitle);
        });
        assertTrue(driver.findElement(By.tagName("main")).getText().contains(cancelReason));
        driver.findElement(By.xpath("//div[@aria-label='Kiểu lịch']//button[normalize-space(.)='Tháng']")).click();
        wait.until(d -> d.findElement(By.tagName("main")).getText().contains(draftTitle));
        saveEvidenceScreenshot("E2E-UI-11_CalendarOwnerWeekMonth.png");
    }

    @Test
    @DisplayName("E2E-UI-04: Điểm danh QR ngoại tuyến (CDP offline) → hàng đợi QueueBar/Panel → kết nối lại đồng bộ ACCEPTED")
    void e2eUi04_offlineQrQueueAndSyncOnReconnect() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL cho kiểm thử hàng đợi ngoại tuyến");

        UUID classId = UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID);
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String svLogin = "e2eui4_sv_" + tag;
        UUID svId = DB.createTemporaryUser(svLogin, SeleniumConfig.demoPassword(), "SV Offline E2E",
                SeleniumTestDataFactory.uniqueStudentCode(), classId, "STUDENT", "ACTIVE");
        trackUserForCleanup(svId);

        String ownerToken = apiLogin(SeleniumConfig.OWNER_01);
        String eventTitle = SeleniumTestDataFactory.uniqueTitle("[QE51-OFF] Offline QR Sync");
        java.util.Map<String, Object> payload = SeleniumTestDataFactory.activeNowEventPayload(
                eventTitle, 20, List.of(SeleniumConfig.CLASS_K49CNTT1_ID));
        payload.put("allowOfflineSync", true);
        String eventId = apiCreateAndPublishEvent(ownerToken, payload);
        DB.insertRegistration(UUID.fromString(eventId), svId, "REGISTERED");

        String qrToken = apiFetchQrToken(ownerToken, eventId);

        LoginPage loginPage = new LoginPage(driver, wait);
        EventDetailPage detailPage = new EventDetailPage(driver, wait);

        loginPage.loginAs(svLogin, SeleniumConfig.demoPassword());
        waitForPath("/events");
        detailPage.open(eventId);
        wait.until(d -> detailPage.isAttendanceSlotVisible());

        // Go offline via CDP Network.emulateNetworkConditions
        setBrowserOffline(true);
        wait.until(ExpectedConditions.visibilityOfElementLocated(By.cssSelector("[data-testid='offline-queue-bar']")));
        detailPage.submitManualQrToken(qrToken);
        WebElement queuePanel = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("[data-testid='event-offline-queue-panel']")));
        assertTrue(queuePanel.getText().contains("Chờ đồng bộ"));
        saveEvidenceScreenshot("E2E-UI-12_OfflineQrQueuedPending.png");

        // Reconnect and allow auto-sync (or click "Thử đồng bộ" inside event-offline-queue-panel)
        setBrowserOffline(false);
        wait.until(d -> {
            List<WebElement> syncBtns = d.findElements(
                    By.xpath("//*[@data-testid='event-offline-queue-panel']//button[contains(normalize-space(.), 'Thử đồng bộ')]"));
            if (!syncBtns.isEmpty()) {
                try {
                    WebElement btn = syncBtns.get(0);
                    if (btn.isEnabled()) {
                        scrollIntoView(btn);
                        btn.click();
                    }
                } catch (Exception ignored) {
                    // Auto-sync may disable or remove the button mid-click.
                }
            }
            String panelText = d.findElements(By.cssSelector("[data-testid='event-offline-queue-panel']")).stream()
                    .findFirst().map(WebElement::getText).orElse("");
            return panelText.contains("Đã đồng bộ thành công")
                    || d.findElement(By.tagName("main")).getText().contains("Điểm danh thành công!");
        });
        saveEvidenceScreenshot("E2E-UI-13_OfflineQrSyncedAccepted.png");
    }

    @Test
    @DisplayName("E2E-UI-05: Admin phát liên kết đặt lại MK (/admin/users) → /set-password → đăng nhập MK mới → tra cứu Audit Logs")
    void e2eUi05_adminUsersCredentialLinkResetPasswordAndAuditLogs() throws Exception {
        assumeTrue(DB.isAvailable(), "Yêu cầu PostgreSQL cho kiểm thử quản trị tài khoản & audit");

        UUID classId = UUID.fromString(SeleniumConfig.CLASS_K49CNTT1_ID);
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String targetLogin = "e2eui5_usr_" + tag;
        UUID targetId = DB.createTemporaryUser(targetLogin, SeleniumConfig.demoPassword(), "Nguoi Dung Reset MK",
                SeleniumTestDataFactory.uniqueStudentCode(), classId, "STUDENT", "ACTIVE");
        trackUserForCleanup(targetId);

        LoginPage loginPage = new LoginPage(driver, wait);

        // 1. Admin searches user and issues PASSWORD_RESET link
        loginPage.loginAs(SeleniumConfig.ADMIN_01, SeleniumConfig.demoPassword());
        waitForPath("/admin/assignments");
        openPath("/admin/users");
        WebElement keywordInput = wait.until(ExpectedConditions.visibilityOfElementLocated(By.id("admin-users-keyword")));
        clearAndType(keywordInput, targetLogin);
        wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//form[@aria-label='Tìm tài khoản']//button[@type='submit']"))).click();
        WebElement row = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.xpath("//table//tr[contains(., '" + targetLogin + "')]")));
        row.findElement(By.xpath(".//button[contains(normalize-space(.), 'Phát liên kết')]")).click();

        WebElement dialog = wait.until(ExpectedConditions.visibilityOfElementLocated(By.cssSelector("div[role='dialog']")));
        WebElement resetRadio = dialog.findElement(By.cssSelector("input[type='radio'][value='PASSWORD_RESET']"));
        resetRadio.click();
        dialog.findElement(By.xpath(".//button[contains(normalize-space(.), 'Phát liên kết')]")).click();
        WebElement linkInput = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("div[role='dialog'] input[readonly]")));
        String issuedLink = linkInput.getAttribute("value");
        assertTrue(issuedLink != null && issuedLink.contains("token=") && issuedLink.contains("purpose=PASSWORD_RESET"),
                "Liên kết phát ra phải chứa token và purpose=PASSWORD_RESET");
        saveEvidenceScreenshot("E2E-UI-14_AdminIssuedResetLinkDialog.png");
        dialog.findElement(By.xpath(".//button[normalize-space(.)='Đóng']")).click();

        // 2. User opens /set-password link and resets password
        clearBrowserStorage();
        if (issuedLink.startsWith("http://") || issuedLink.startsWith("https://")) {
            driver.get(issuedLink);
        } else {
            openPath(issuedLink);
        }
        String newPassword = "NewPass@12345";
        WebElement newPwInput = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("input[name='newPassword']")));
        clearAndType(newPwInput, newPassword);
        WebElement confirmPwInput = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("input[name='confirmPassword']")));
        clearAndType(confirmPwInput, newPassword);
        driver.findElement(By.cssSelector("main form button[type='submit'], form button[type='submit']")).click();
        wait.until(d -> d.findElement(By.cssSelector("div[role='status']")).getText().contains("đặt lại"));

        // 3. Login with new password succeeds
        clearBrowserStorage();
        loginPage.loginAs(targetLogin, newPassword);
        waitForPath("/events");

        // 4. Admin opens deep-linked Audit Logs and opens detail drawer
        clearBrowserStorage();
        loginPage.loginAs(SeleniumConfig.ADMIN_01, SeleniumConfig.demoPassword());
        waitForPath("/admin/assignments");
        openPath("/admin/audit-logs?targetType=USER&targetId=" + targetId);
        WebElement detailBtn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//table//tbody//tr[1]//button[normalize-space(.)='Chi tiết']")));
        detailBtn.click();
        WebElement detailsJson = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.cssSelector("[data-testid='audit-details-json']")));
        assertTrue(detailsJson.getText().contains("{") && !detailsJson.getText().isBlank());
        saveEvidenceScreenshot("E2E-UI-15_AuditLogDetailDrawer.png");
    }
}
