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
 * Page Object for EvidenceReviewPage (/review — CLASS_REPRESENTATIVE / BCS, QE-43 / QE-162).
 */
public class ReviewEvidencePage {

    private static final By PAGE_HEADING = By.cssSelector("main h1");
    private static final By LOADING_SKELETON = By.cssSelector("[data-testid='review-queue-loading']");
    private static final By EVENT_FILTER_SELECT = By.id("review-event-filter");
    private static final By REFRESH_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Làm mới')]");
    private static final By QUEUE_SECTION = By.cssSelector("section[aria-label='Danh sách hồ sơ minh chứng']");
    private static final By DETAIL_SECTION = By.cssSelector("section[aria-label='Chi tiết hồ sơ minh chứng']");
    private static final By PROXY_BANNER = By.cssSelector("[data-testid='proxy-review-banner']");
    private static final By APPROVE_NOTE_INPUT = By.id("approve-note-input");
    private static final By APPROVE_BTN = By.xpath("//section[@aria-label='Chi tiết hồ sơ minh chứng']//button[contains(normalize-space(.), 'Phê duyệt (ACCEPTED)')]");
    private static final By REJECT_REASON_INPUT = By.id("reject-reason-input");
    private static final By REJECT_REASON_ERROR = By.id("reject-reason-error");
    private static final By REJECT_BTN = By.xpath("//section[@aria-label='Chi tiết hồ sơ minh chứng']//button[contains(normalize-space(.), 'Từ chối minh chứng (REJECTED)')]");
    private static final By DECIDED_SUMMARY = By.cssSelector("[data-testid='evidence-decided-summary']");

    private final WebDriver driver;
    private final WebDriverWait wait;

    public ReviewEvidencePage(WebDriver driver, WebDriverWait wait) {
        this.driver = driver;
        this.wait = wait;
    }

    public ReviewEvidencePage open() {
        driver.get(SeleniumConfig.feBaseUrl() + "/review");
        waitUntilLoaded();
        return this;
    }

    public ReviewEvidencePage waitUntilLoaded() {
        wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING));
        wait.until(ExpectedConditions.invisibilityOfElementLocated(LOADING_SKELETON));
        return this;
    }

    public String getHeading() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING)).getText();
    }

    public ReviewEvidencePage selectStatusTab(String tabLabel) {
        WebElement tab = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//div[@role='tablist']//button[@role='tab'][normalize-space(.)='" + tabLabel + "']")));
        tab.click();
        waitUntilLoaded();
        return this;
    }

    public ReviewEvidencePage selectEventFilterById(String eventId) {
        WebElement selectEl = wait.until(ExpectedConditions.visibilityOfElementLocated(EVENT_FILTER_SELECT));
        wait.until(d -> new Select(selectEl).getOptions().stream().anyMatch(o -> eventId.equals(o.getAttribute("value"))));
        new Select(selectEl).selectByValue(eventId);
        waitUntilLoaded();
        return this;
    }

    public ReviewEvidencePage selectQueueItem(String textMatch) {
        WebElement itemBtn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//section[@aria-label='Danh sách hồ sơ minh chứng']//button[contains(normalize-space(.), '" + textMatch + "')]")));
        scrollTo(itemBtn);
        itemBtn.click();
        wait.until(d -> getDetailText().contains(textMatch));
        return this;
    }

    public String getQueueText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(QUEUE_SECTION)).getText();
    }

    public String getDetailText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(DETAIL_SECTION)).getText();
    }

    public boolean isProxyReviewBannerVisible() {
        List<WebElement> els = driver.findElements(PROXY_BANNER);
        return !els.isEmpty() && els.get(0).isDisplayed();
    }

    public boolean waitForSecureBlobImageLoaded() {
        return wait.until(d -> {
            List<WebElement> imgs = d.findElements(By.cssSelector("section[aria-label='Chi tiết hồ sơ minh chứng'] img"));
            if (imgs.isEmpty()) {
                return false;
            }
            WebElement img = imgs.get(0);
            String src = img.getAttribute("src");
            Object width = ((JavascriptExecutor) d).executeScript("return arguments[0].naturalWidth || 0;", img);
            return src != null && src.startsWith("blob:") && width instanceof Number n && n.intValue() > 0;
        });
    }

    public void approveSelected(String optionalNote) {
        if (optionalNote != null && !optionalNote.isEmpty()) {
            WebElement noteInput = wait.until(ExpectedConditions.visibilityOfElementLocated(APPROVE_NOTE_INPUT));
            scrollTo(noteInput);
            noteInput.click();
            noteInput.sendKeys(Keys.chord(Keys.CONTROL, "a"));
            noteInput.sendKeys(Keys.BACK_SPACE);
            noteInput.sendKeys(optionalNote);
        }
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(APPROVE_BTN));
        scrollTo(btn);
        btn.click();
    }

    public void rejectSelected(String reason) {
        WebElement reasonInput = wait.until(ExpectedConditions.visibilityOfElementLocated(REJECT_REASON_INPUT));
        scrollTo(reasonInput);
        reasonInput.click();
        reasonInput.sendKeys(Keys.chord(Keys.CONTROL, "a"));
        reasonInput.sendKeys(Keys.BACK_SPACE);
        if (reason != null && !reason.isEmpty()) {
            reasonInput.sendKeys(reason);
        }
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(REJECT_BTN));
        scrollTo(btn);
        btn.click();
    }

    public String getRejectReasonErrorText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(REJECT_REASON_ERROR)).getText();
    }

    public String waitForDecidedSummaryText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(DECIDED_SUMMARY)).getText();
    }

    public void clickRefresh() {
        wait.until(ExpectedConditions.elementToBeClickable(REFRESH_BTN)).click();
    }

    private void scrollTo(WebElement el) {
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", el);
    }
}
