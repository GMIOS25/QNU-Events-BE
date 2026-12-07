package SeleniumTest.pages;

import SeleniumTest.config.SeleniumConfig;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.nio.file.Path;
import java.util.List;

/**
 * Page Object for EventDetailPage (/events/:id), covering Preview & Publish Modal,
 * EventControlPanel (QE-32), Quota Pools table (QE-12), RegistrationSlot (QE-29/QE-40),
 * and AttendanceSlot (QR, GPS QE-55, Evidence QE-42, Proxy QE-19, Secure Viewer QE-162).
 */
public class EventDetailPage {

    private static final By EVENT_TITLE = By.cssSelector("main h1");
    private static final By BACK_TO_LIST_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Quay lại danh sách')]");
    private static final By EDIT_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Chỉnh sửa')]");
    private static final By PREVIEW_PUBLISH_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Xem trước & Công bố')]");
    private static final By OPEN_QR_SCREEN_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Màn hình chiếu QR')]");
    private static final By ERROR_BANNER = By.cssSelector("main div[role='alert']");
    private static final By STATUS_BANNER = By.cssSelector("main div[role='status']");
    private static final By DISMISS_ERROR_BTN = By.cssSelector("main button[aria-label='Đóng thông báo lỗi']");

    // EventControlPanel (QE-32)
    private static final By CONTROL_PANEL = By.xpath("//section[@aria-labelledby='event-control-heading']");
    private static final By CANCEL_REASON_INPUT = By.id("event-cancel-reason");
    private static final By CANCEL_EVENT_BTN = By.xpath("//section[@aria-labelledby='event-control-heading']//button[normalize-space(.)='Hủy sự kiện']");
    private static final By DIALOG = By.cssSelector("div[role='dialog']");
    private static final By DIALOG_CONFIRM_CANCEL_EVENT_BTN = By.xpath("//div[@role='dialog']//button[normalize-space(.)='Hủy sự kiện']");

    // Pools Table (QE-12)
    private static final By POOLS_TABLE = By.xpath("//table[.//caption[contains(normalize-space(.), 'Các pool giữ chỗ')]]");

    // Preview & Publish Modal
    private static final By PREVIEW_MODAL = By.xpath("//div[contains(@class,'fixed')][.//button[contains(normalize-space(.), 'Xác nhận công bố')]]");
    private static final By PREVIEW_CONFIRM_CHECKBOX = By.xpath("//div[contains(@class,'fixed')]//input[@type='checkbox']");
    private static final By PREVIEW_CANCEL_BTN = By.xpath("//div[contains(@class,'fixed')]//button[contains(normalize-space(.), 'Hủy bỏ')]");
    private static final By PREVIEW_CONFIRM_BTN = By.xpath("//div[contains(@class,'fixed')]//button[contains(normalize-space(.), 'Xác nhận công bố')]");

    // RegistrationSlot (QE-29, QE-40)
    private static final By REGISTER_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Đăng ký giữ chỗ')]");
    private static final By JOIN_WAITLIST_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Đăng ký danh sách chờ')]");
    private static final By WAITLIST_STATUS_PANEL = By.cssSelector("[data-testid='waitlist-status-panel']");
    private static final By WAITLIST_POSITION_BADGE = By.cssSelector("[data-testid='waitlist-position-badge']");
    private static final By CANCEL_REGISTRATION_BTN = By.xpath("//main//button[normalize-space(.)='Hủy đăng ký']");
    private static final By CANCEL_CUTOFF_NOTICE = By.id("cancel-cutoff-notice");
    private static final By DIALOG_CONFIRM_CANCEL_REG_BTN = By.xpath("//div[@role='dialog']//button[normalize-space(.)='Xác nhận hủy']");

    // AttendanceSlot (QR, GPS, Evidence, Proxy, Secure Viewer)
    private static final By ATTENDANCE_HEADING = By.xpath("//main//h3[contains(normalize-space(.), 'Điểm danh sự kiện')]");
    private static final By ATTEMPT_COUNTER_BADGE = By.cssSelector("[data-testid='attempt-counter-badge']");
    private static final By CAMERA_TOGGLE_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Quét mã QR bằng Camera') or contains(normalize-space(.), 'Tắt Camera Quét')]");
    private static final By CLOSE_CAMERA_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Đóng camera')]");
    private static final By QR_READER_CONTAINER = By.id("qr-reader-container");
    private static final By MANUAL_TOKEN_INPUT = By.cssSelector("main input[placeholder*='Dán chuỗi token dự phòng'], main input[placeholder='Chức năng đã bị khóa']");
    private static final By SUBMIT_TOKEN_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Gửi mã')]");

    // GPS
    private static final By GPS_ATTENDANCE_PANEL = By.cssSelector("[data-testid='gps-attendance-panel']");
    private static final By GPS_CHECKIN_BTN = By.xpath("//div[@data-testid='gps-attendance-panel']//button[contains(normalize-space(.), 'Lấy vị trí & Điểm danh GPS')]");
    private static final By GPS_ACCEPTED_DISTANCE = By.cssSelector("[data-testid='gps-accepted-distance']");

    // Evidence & Proxy
    private static final By EVIDENCE_FALLBACK_TOGGLE_BTN = By.xpath("//div[@data-testid='evidence-fallback-section']//button[contains(normalize-space(.), 'Nộp ảnh minh chứng') or contains(normalize-space(.), 'Ẩn nộp minh chứng')]");
    private static final By EVIDENCE_FILE_INPUT = By.cssSelector("[data-testid='evidence-file-input']");
    private static final By EVIDENCE_SUBMIT_BTN = By.cssSelector("form[data-testid='evidence-uploader'] button[type='submit']");
    private static final By EVIDENCE_FIELD_ERROR = By.cssSelector("[data-testid='evidence-field-error']");
    private static final By EVIDENCE_PENDING_CARD = By.cssSelector("[data-testid='evidence-pending-card']");
    private static final By EVIDENCE_REJECTED_CARD = By.cssSelector("[data-testid='evidence-rejected-card']");
    private static final By ATTENDANCE_PROXY_BADGE = By.cssSelector("[data-testid='attendance-proxy-badge']");
    private static final By PROXY_SECTION_TOGGLE_BTN = By.xpath("//div[@data-testid='proxy-attendance-section']//button[contains(normalize-space(.), 'Điểm danh hộ cho bạn') or contains(normalize-space(.), 'Ẩn điểm danh hộ')]");
    private static final By PROXY_STUDENT_CODE_INPUT = By.cssSelector("[data-testid='proxy-student-code-input']");
    private static final By PROXY_FILE_INPUT = By.cssSelector("[data-testid='proxy-file-input']");
    private static final By PROXY_SUBMIT_BTN = By.cssSelector("form[data-testid='proxy-evidence-uploader'] button[type='submit']");
    private static final By PROXY_SUBMITTED_CARD = By.cssSelector("[data-testid='proxy-submitted-card']");
    private static final By OWN_EVIDENCE_TOGGLE_BTN = By.xpath("//main//button[normalize-space(.)='Xem ảnh đã nộp' or normalize-space(.)='Ẩn ảnh đã nộp']");

    private final WebDriver driver;
    private final WebDriverWait wait;

    public EventDetailPage(WebDriver driver, WebDriverWait wait) {
        this.driver = driver;
        this.wait = wait;
    }

    public EventDetailPage open(String eventId) {
        driver.get(SeleniumConfig.feBaseUrl() + "/events/" + eventId);
        waitUntilReady();
        return this;
    }

    public EventDetailPage waitUntilReady() {
        wait.until(d -> !d.findElements(EVENT_TITLE).isEmpty() || !d.findElements(ERROR_BANNER).isEmpty());
        return this;
    }

    public String getTitle() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(EVENT_TITLE)).getText();
    }

    public String getMainText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(By.tagName("main"))).getText();
    }

    public void clickBackToList() {
        wait.until(ExpectedConditions.elementToBeClickable(BACK_TO_LIST_BTN)).click();
    }

    public boolean isEditButtonVisible() {
        return isVisible(EDIT_BTN);
    }

    public void clickEdit() {
        wait.until(ExpectedConditions.elementToBeClickable(EDIT_BTN)).click();
    }

    public boolean isPreviewPublishButtonVisible() {
        return isVisible(PREVIEW_PUBLISH_BTN);
    }

    public void clickPreviewAndPublish() {
        wait.until(ExpectedConditions.elementToBeClickable(PREVIEW_PUBLISH_BTN)).click();
    }

    public boolean isOpenQrScreenButtonVisible() {
        return isVisible(OPEN_QR_SCREEN_BTN);
    }

    public void clickOpenQrScreen() {
        wait.until(ExpectedConditions.elementToBeClickable(OPEN_QR_SCREEN_BTN)).click();
    }

    public String getErrorBannerText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(ERROR_BANNER)).getText();
    }

    public boolean isErrorBannerVisible() {
        return isVisible(ERROR_BANNER);
    }

    public String getStatusBannerText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(STATUS_BANNER)).getText();
    }

    public void dismissErrorBanner() {
        wait.until(ExpectedConditions.elementToBeClickable(DISMISS_ERROR_BTN)).click();
    }

    // --- EventControlPanel (QE-32) ---

    public boolean isControlPanelVisible() {
        return isVisible(CONTROL_PANEL);
    }

    public String getControlPanelText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(CONTROL_PANEL)).getText();
    }

    public void clickControlPanelAction(String buttonLabel) {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//section[@aria-labelledby='event-control-heading']//button[normalize-space(.)='" + buttonLabel + "']")));
        scrollTo(btn);
        btn.click();
    }

    public void fillCancelEventReason(String reason) {
        WebElement ta = wait.until(ExpectedConditions.visibilityOfElementLocated(CANCEL_REASON_INPUT));
        scrollTo(ta);
        ta.click();
        ta.sendKeys(Keys.chord(Keys.CONTROL, "a"));
        ta.sendKeys(Keys.BACK_SPACE);
        if (reason != null && !reason.isEmpty()) {
            ta.sendKeys(reason);
        }
    }

    public void clickCancelEventButton() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(CANCEL_EVENT_BTN));
        scrollTo(btn);
        btn.click();
    }

    public String waitForDialogText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(DIALOG)).getText();
    }

    public void confirmCancelEventDialog() {
        wait.until(ExpectedConditions.elementToBeClickable(DIALOG_CONFIRM_CANCEL_EVENT_BTN)).click();
        wait.until(ExpectedConditions.invisibilityOfElementLocated(DIALOG));
    }

    public void waitForEventCancelledNotice() {
        wait.until(d -> getMainText().contains("Sự kiện đã bị hủy"));
    }

    // --- Pools Table (QE-12) ---

    public String getPoolsTableText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(POOLS_TABLE)).getText();
    }

    // --- Preview & Publish Modal ---

    public String waitForPreviewModalText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(PREVIEW_MODAL)).getText();
    }

    public boolean isPreviewModalVisible() {
        return isVisible(PREVIEW_MODAL);
    }

    public boolean isConfirmPublishButtonEnabled() {
        WebElement btn = wait.until(ExpectedConditions.visibilityOfElementLocated(PREVIEW_CONFIRM_BTN));
        return btn.isEnabled();
    }

    public void toggleConfirmPublishCheckbox() {
        wait.until(ExpectedConditions.elementToBeClickable(PREVIEW_CONFIRM_CHECKBOX)).click();
    }

    public void clickCancelPreviewModal() {
        wait.until(ExpectedConditions.elementToBeClickable(PREVIEW_CANCEL_BTN)).click();
        wait.until(ExpectedConditions.invisibilityOfElementLocated(PREVIEW_MODAL));
    }

    public void clickConfirmPublish() {
        wait.until(ExpectedConditions.elementToBeClickable(PREVIEW_CONFIRM_BTN)).click();
    }

    // --- RegistrationSlot (QE-29, QE-40) ---

    public boolean isRegisterButtonVisible() {
        return isVisible(REGISTER_BTN);
    }

    public WebElement getRegisterButton() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(REGISTER_BTN));
    }

    public void clickRegisterButton() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(REGISTER_BTN));
        scrollTo(btn);
        btn.click();
    }

    public boolean isJoinWaitlistButtonVisible() {
        return isVisible(JOIN_WAITLIST_BTN);
    }

    public void clickJoinWaitlistButton() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(JOIN_WAITLIST_BTN));
        scrollTo(btn);
        btn.click();
    }

    public void waitForRegisteredSuccess() {
        wait.until(d -> getMainText().contains("Bạn đã giữ chỗ thành công!"));
    }

    public void waitForWaitlistPanel() {
        wait.until(ExpectedConditions.visibilityOfElementLocated(WAITLIST_STATUS_PANEL));
    }

    public String getWaitlistPositionText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(WAITLIST_POSITION_BADGE)).getText();
    }

    public boolean isCancelRegistrationButtonVisible() {
        return isVisible(CANCEL_REGISTRATION_BTN);
    }

    public boolean isCancelRegistrationButtonEnabled() {
        WebElement btn = wait.until(ExpectedConditions.visibilityOfElementLocated(CANCEL_REGISTRATION_BTN));
        return btn.isEnabled();
    }

    public void clickCancelRegistrationButton() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(CANCEL_REGISTRATION_BTN));
        scrollTo(btn);
        btn.click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(DIALOG));
    }

    public void confirmCancelRegistrationDialog() {
        wait.until(ExpectedConditions.elementToBeClickable(DIALOG_CONFIRM_CANCEL_REG_BTN)).click();
        wait.until(ExpectedConditions.invisibilityOfElementLocated(DIALOG));
    }

    public String getCancelCutoffNoticeText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(CANCEL_CUTOFF_NOTICE)).getText();
    }

    // --- AttendanceSlot (QR, GPS, Evidence, Proxy, Secure Viewer) ---

    public boolean isAttendanceSlotVisible() {
        return isVisible(ATTENDANCE_HEADING);
    }

    public boolean isGpsAttendancePanelVisible() {
        return isVisible(GPS_ATTENDANCE_PANEL);
    }

    public void clickGpsCheckInButton() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(GPS_CHECKIN_BTN));
        scrollTo(btn);
        btn.click();
    }

    public String getGpsAcceptedDistanceText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(GPS_ACCEPTED_DISTANCE)).getText();
    }

    public String getAttemptCounterText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(ATTEMPT_COUNTER_BADGE)).getText();
    }

    public void clickToggleCamera() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(CAMERA_TOGGLE_BTN));
        scrollTo(btn);
        btn.click();
    }

    public boolean isCameraToggleEnabled() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(CAMERA_TOGGLE_BTN)).isEnabled();
    }

    public boolean isQrReaderContainerVisible() {
        return isVisible(QR_READER_CONTAINER);
    }

    public void clickCloseCamera() {
        wait.until(ExpectedConditions.elementToBeClickable(CLOSE_CAMERA_BTN)).click();
    }

    public void enterManualQrToken(String token) {
        WebElement input = wait.until(ExpectedConditions.visibilityOfElementLocated(MANUAL_TOKEN_INPUT));
        scrollTo(input);
        input.click();
        input.sendKeys(Keys.chord(Keys.CONTROL, "a"));
        input.sendKeys(Keys.BACK_SPACE);
        if (token != null && !token.isEmpty()) {
            input.sendKeys(token);
        }
    }

    public boolean isManualTokenInputEnabled() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(MANUAL_TOKEN_INPUT)).isEnabled();
    }

    public boolean isSubmitTokenButtonEnabled() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(SUBMIT_TOKEN_BTN)).isEnabled();
    }

    public void clickSubmitManualToken() {
        wait.until(ExpectedConditions.elementToBeClickable(SUBMIT_TOKEN_BTN)).click();
    }

    public void submitManualQrToken(String token) {
        enterManualQrToken(token);
        clickSubmitManualToken();
    }

    public void waitForCheckInSuccess() {
        wait.until(d -> getMainText().contains("Điểm danh thành công!"));
    }

    public void ensureEvidenceUploaderOpen() {
        if (!isVisible(EVIDENCE_FILE_INPUT) && isVisible(EVIDENCE_FALLBACK_TOGGLE_BTN)) {
            WebElement toggle = wait.until(ExpectedConditions.elementToBeClickable(EVIDENCE_FALLBACK_TOGGLE_BTN));
            scrollTo(toggle);
            toggle.click();
        }
        wait.until(ExpectedConditions.presenceOfElementLocated(EVIDENCE_FILE_INPUT));
    }

    public void selectEvidenceFile(Path file) {
        ensureEvidenceUploaderOpen();
        WebElement input = wait.until(ExpectedConditions.presenceOfElementLocated(EVIDENCE_FILE_INPUT));
        scrollTo(input);
        input.sendKeys(file.toAbsolutePath().toString());
    }

    public void uploadEvidenceFile(Path file) {
        selectEvidenceFile(file);
        WebElement submit = wait.until(ExpectedConditions.elementToBeClickable(EVIDENCE_SUBMIT_BTN));
        scrollTo(submit);
        submit.click();
    }

    public String getEvidenceFieldErrorText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(EVIDENCE_FIELD_ERROR)).getText();
    }

    public String waitForEvidencePendingCardText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(EVIDENCE_PENDING_CARD)).getText();
    }

    public boolean isEvidenceRejectedCardVisible() {
        return isVisible(EVIDENCE_REJECTED_CARD);
    }

    public boolean isAttendanceProxyBadgeVisible() {
        return isVisible(ATTENDANCE_PROXY_BADGE);
    }

    public void openProxyUploader() {
        if (!isVisible(PROXY_STUDENT_CODE_INPUT)) {
            WebElement toggle = wait.until(ExpectedConditions.elementToBeClickable(PROXY_SECTION_TOGGLE_BTN));
            scrollTo(toggle);
            toggle.click();
        }
        wait.until(ExpectedConditions.visibilityOfElementLocated(PROXY_STUDENT_CODE_INPUT));
    }

    public void submitProxyEvidence(String targetStudentCode, Path file) {
        openProxyUploader();
        WebElement codeInput = wait.until(ExpectedConditions.visibilityOfElementLocated(PROXY_STUDENT_CODE_INPUT));
        scrollTo(codeInput);
        codeInput.click();
        codeInput.sendKeys(Keys.chord(Keys.CONTROL, "a"));
        codeInput.sendKeys(Keys.BACK_SPACE);
        codeInput.sendKeys(targetStudentCode);

        WebElement fileInput = wait.until(ExpectedConditions.presenceOfElementLocated(PROXY_FILE_INPUT));
        fileInput.sendKeys(file.toAbsolutePath().toString());

        WebElement submit = wait.until(ExpectedConditions.elementToBeClickable(PROXY_SUBMIT_BTN));
        scrollTo(submit);
        submit.click();
    }

    public String waitForProxySubmittedCardText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(PROXY_SUBMITTED_CARD)).getText();
    }

    public void clickOwnEvidenceToggle() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(OWN_EVIDENCE_TOGGLE_BTN));
        scrollTo(btn);
        btn.click();
    }

    public boolean waitForOwnEvidenceBlobImageLoaded() {
        return wait.until(d -> {
            List<WebElement> imgs = d.findElements(By.cssSelector("main img[alt='Ảnh minh chứng của tôi']"));
            if (imgs.isEmpty()) {
                return false;
            }
            WebElement img = imgs.get(0);
            String src = img.getAttribute("src");
            Object width = ((JavascriptExecutor) d).executeScript("return arguments[0].naturalWidth || 0;", img);
            return src != null && src.startsWith("blob:") && width instanceof Number n && n.intValue() > 0;
        });
    }

    public List<WebElement> findStatusBadgesWithIcons() {
        return driver.findElements(By.xpath(
                "//main//span[contains(@class,'rounded-full') and .//*[local-name()='svg' and @aria-hidden='true']]"));
    }

    private void scrollTo(WebElement el) {
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", el);
    }

    private boolean isVisible(By locator) {
        List<WebElement> els = driver.findElements(locator);
        return !els.isEmpty() && els.get(0).isDisplayed();
    }
}
