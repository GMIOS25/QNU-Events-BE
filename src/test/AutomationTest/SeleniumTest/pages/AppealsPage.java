package SeleniumTest.pages;

import SeleniumTest.config.SeleniumConfig;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.Select;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.util.List;

/**
 * Page Object covering Student AppealModal + AppealTimeline (QE-156)
 * and Reviewer AppealReviewPage + AppealDecisionPanel (/advisor/appeals & /owner/appeals, QE-159).
 */
public class AppealsPage {

    // Student AppealModal
    private static final By APPEAL_MODAL = By.cssSelector("div[role='dialog'][aria-labelledby='appeal-modal-title']");
    private static final By APPEAL_MODAL_CLOSE_BTN = By.cssSelector("div[role='dialog'][aria-labelledby='appeal-modal-title'] button[aria-label='Đóng']");
    private static final By APPEAL_CATEGORY_SELECT = By.id("appeal-category");
    private static final By APPEAL_REASON_TEXTAREA = By.id("appeal-reason");
    private static final By APPEAL_ESCALATE_REASON_TEXTAREA = By.id("appeal-escalate-reason");
    private static final By SUBMIT_ROUND1_BTN = By.xpath("//div[@role='dialog'][@aria-labelledby='appeal-modal-title']//button[normalize-space(.)='Gửi khiếu nại']");
    private static final By SUBMIT_ROUND2_BTN = By.xpath("//div[@role='dialog'][@aria-labelledby='appeal-modal-title']//button[normalize-space(.)='Gửi phúc khảo']");
    private static final By APPEAL_R1_DECISION = By.cssSelector("[data-testid='appeal-r1-decision']");
    private static final By APPEAL_R2_DECISION = By.cssSelector("[data-testid='appeal-r2-decision']");
    private static final By APPEAL_ESCALATE_WINDOW = By.cssSelector("[data-testid='appeal-escalate-window']");

    // Reviewer Queue & AppealDecisionPanel
    private static final By PAGE_HEADING = By.cssSelector("main h1");
    private static final By LOADING_LIST = By.xpath("//main//*[contains(text(), 'Đang tải danh sách đơn')]");
    private static final By STATUS_FILTER = By.id("appeal-status-filter");
    private static final By DECISION_PANEL = By.cssSelector("div[role='dialog'][aria-labelledby='appeal-review-title']");
    private static final By DECISION_PANEL_CLOSE_BTN = By.cssSelector("div[role='dialog'][aria-labelledby='appeal-review-title'] button[aria-label='Đóng']");
    private static final By DECISION_PARENT_SUMMARY = By.cssSelector("[data-testid='appeal-parent-summary']");
    private static final By DECISION_NOTE_TEXTAREA = By.id("decision-note");
    private static final By DECISION_ACCEPT_BTN = By.xpath("//div[@role='dialog'][@aria-labelledby='appeal-review-title']//button[contains(normalize-space(.), 'Chấp nhận')]");
    private static final By DECISION_REJECT_BTN = By.xpath("//div[@role='dialog'][@aria-labelledby='appeal-review-title']//button[contains(normalize-space(.), 'Bác đơn')]");
    private static final By DECISION_RESULT = By.cssSelector("[data-testid='appeal-review-result']");
    private static final By DECISION_STATUS = By.cssSelector("[data-testid='appeal-review-status']");

    private final WebDriver driver;
    private final WebDriverWait wait;

    public AppealsPage(WebDriver driver, WebDriverWait wait) {
        this.driver = driver;
        this.wait = wait;
    }

    // --- Student AppealModal (opened from HistoryPage) ---

    public AppealsPage waitForStudentAppealModal() {
        wait.until(ExpectedConditions.visibilityOfElementLocated(APPEAL_MODAL));
        wait.until(ExpectedConditions.invisibilityOfElementLocated(
                By.xpath("//div[@role='dialog'][@aria-labelledby='appeal-modal-title']//*[contains(text(), 'Đang tải thông tin khiếu nại')]")));
        return this;
    }

    public String getStudentAppealModalText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(APPEAL_MODAL)).getText();
    }

    public void submitRound1Appeal(String categoryValue, String reason) {
        waitForStudentAppealModal();
        WebElement selectEl = wait.until(ExpectedConditions.visibilityOfElementLocated(APPEAL_CATEGORY_SELECT));
        new Select(selectEl).selectByValue(categoryValue);

        WebElement ta = wait.until(ExpectedConditions.visibilityOfElementLocated(APPEAL_REASON_TEXTAREA));
        clearAndType(ta, reason);

        wait.until(ExpectedConditions.elementToBeClickable(SUBMIT_ROUND1_BTN)).click();
        wait.until(d -> getStudentAppealModalText().contains("Đã gửi khiếu nại vòng 1."));
    }

    public void escalateRound2Appeal(String reason) {
        waitForStudentAppealModal();
        WebElement ta = wait.until(ExpectedConditions.visibilityOfElementLocated(APPEAL_ESCALATE_REASON_TEXTAREA));
        clearAndType(ta, reason);

        wait.until(ExpectedConditions.elementToBeClickable(SUBMIT_ROUND2_BTN)).click();
        wait.until(d -> getStudentAppealModalText().contains("Đã gửi phúc khảo vòng 2 lên Ban tổ chức."));
    }

    public String getRound1DecisionText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(APPEAL_R1_DECISION)).getText();
    }

    public String getRound2DecisionText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(APPEAL_R2_DECISION)).getText();
    }

    public boolean isEscalateWindowVisible() {
        List<WebElement> els = driver.findElements(APPEAL_ESCALATE_WINDOW);
        return !els.isEmpty() && els.get(0).isDisplayed();
    }

    public void closeStudentAppealModal() {
        wait.until(ExpectedConditions.elementToBeClickable(APPEAL_MODAL_CLOSE_BTN)).click();
        wait.until(ExpectedConditions.invisibilityOfElementLocated(APPEAL_MODAL));
    }

    // --- Reviewer Queues (/advisor/appeals & /owner/appeals) ---

    public AppealsPage openAdvisorQueue() {
        driver.get(SeleniumConfig.feBaseUrl() + "/advisor/appeals");
        waitUntilQueueLoaded();
        return this;
    }

    public AppealsPage openOwnerQueue() {
        driver.get(SeleniumConfig.feBaseUrl() + "/owner/appeals");
        waitUntilQueueLoaded();
        return this;
    }

    public AppealsPage waitUntilQueueLoaded() {
        wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING));
        wait.until(ExpectedConditions.invisibilityOfElementLocated(LOADING_LIST));
        return this;
    }

    public String getQueueHeading() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING)).getText();
    }

    public AppealsPage selectStatusFilter(String statusValue) {
        WebElement selectEl = wait.until(ExpectedConditions.visibilityOfElementLocated(STATUS_FILTER));
        new Select(selectEl).selectByValue(statusValue);
        waitUntilQueueLoaded();
        return this;
    }

    public void openAppealInQueueByEventTitle(String eventTitleSubstring) {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//main//li[.//*[contains(normalize-space(.), '" + eventTitleSubstring + "')]]"
                        + "//button[contains(normalize-space(.), 'Xem & quyết định') or contains(normalize-space(.), 'Xem chi tiết')]")));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", btn);
        btn.click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(DECISION_PANEL));
    }

    public String getDecisionPanelText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(DECISION_PANEL)).getText();
    }

    public String getParentSummaryText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(DECISION_PARENT_SUMMARY)).getText();
    }

    public void rejectAppealInPanel(String note) {
        WebElement ta = wait.until(ExpectedConditions.visibilityOfElementLocated(DECISION_NOTE_TEXTAREA));
        clearAndType(ta, note);
        wait.until(ExpectedConditions.elementToBeClickable(DECISION_REJECT_BTN)).click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(DECISION_RESULT));
    }

    public void acceptAppealInPanel(String optionalNote) {
        if (optionalNote != null && !optionalNote.isEmpty()) {
            WebElement ta = wait.until(ExpectedConditions.visibilityOfElementLocated(DECISION_NOTE_TEXTAREA));
            clearAndType(ta, optionalNote);
        }
        wait.until(ExpectedConditions.elementToBeClickable(DECISION_ACCEPT_BTN)).click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(DECISION_RESULT));
    }

    public String getDecisionResultText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(DECISION_RESULT)).getText();
    }

    public String getDecisionStatusText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(DECISION_STATUS)).getText();
    }

    public void closeDecisionPanel() {
        wait.until(ExpectedConditions.elementToBeClickable(DECISION_PANEL_CLOSE_BTN)).click();
        wait.until(ExpectedConditions.invisibilityOfElementLocated(DECISION_PANEL));
    }

    private void clearAndType(WebElement element, String text) {
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", element);
        element.click();
        element.sendKeys(Keys.chord(Keys.CONTROL, "a"));
        element.sendKeys(Keys.BACK_SPACE);
        if (text != null && !text.isEmpty()) {
            element.sendKeys(text);
        }
    }
}
