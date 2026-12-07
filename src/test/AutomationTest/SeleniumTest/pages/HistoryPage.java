package SeleniumTest.pages;

import SeleniumTest.config.SeleniumConfig;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.Select;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.util.List;

/**
 * Page Object for HistoryPage (/history), updated for Sprint 2 filters, MyEvidenceDialog (QE-162),
 * AppealModal trigger (QE-156), and quick cancel (QE-40).
 */
public class HistoryPage {

    private static final By PAGE_HEADING = By.cssSelector("main h1");
    private static final By LOADING_INDICATOR = By.xpath("//main//*[contains(text(), 'Đang tải lịch sử tham gia sự kiện')]");
    private static final By EXPLORE_EVENTS_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Khám phá sự kiện')]");
    private static final By ERROR_BOX = By.xpath("//main//*[contains(text(), 'Không thể tải dữ liệu lịch sử sự kiện')]");
    private static final By FILTER_ATTENDANCE = By.id("filter-attendance");
    private static final By FILTER_UPCOMING = By.id("filter-upcoming");
    private static final By RESET_FILTERS_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Đặt lại')]");
    private static final By MY_EVIDENCE_DIALOG = By.cssSelector("div[role='dialog'][aria-labelledby='my-evidence-title']");
    private static final By MY_EVIDENCE_CLOSE_BTN = By.cssSelector("div[role='dialog'][aria-labelledby='my-evidence-title'] button[aria-label='Đóng']");
    private static final By DIALOG = By.cssSelector("div[role='dialog']");
    private static final By DIALOG_CONFIRM_CANCEL_BTN = By.xpath("//div[@role='dialog']//button[normalize-space(.)='Xác nhận hủy']");
    private static final By STATUS_BANNER = By.cssSelector("main div[role='status']");

    private final WebDriver driver;
    private final WebDriverWait wait;

    public HistoryPage(WebDriver driver, WebDriverWait wait) {
        this.driver = driver;
        this.wait = wait;
    }

    public HistoryPage open() {
        driver.get(SeleniumConfig.feBaseUrl() + "/history");
        waitUntilLoaded();
        return this;
    }

    public HistoryPage waitUntilLoaded() {
        wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING));
        wait.until(ExpectedConditions.invisibilityOfElementLocated(LOADING_INDICATOR));
        return this;
    }

    public String getHeading() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING)).getText();
    }

    public String getKpiValue(String kpiLabel) {
        WebElement valueEl = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.xpath("//main//p[normalize-space(.)='" + kpiLabel + "']/following-sibling::p[1]")));
        return valueEl.getText().trim();
    }

    public String getMainText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(By.tagName("main"))).getText();
    }

    public void selectAttendanceStatusFilter(String statusValue) {
        WebElement selectEl = wait.until(ExpectedConditions.visibilityOfElementLocated(FILTER_ATTENDANCE));
        new Select(selectEl).selectByValue(statusValue);
        waitUntilLoaded();
    }

    public void selectUpcomingFilter(String value) {
        WebElement selectEl = wait.until(ExpectedConditions.visibilityOfElementLocated(FILTER_UPCOMING));
        new Select(selectEl).selectByValue(value);
        waitUntilLoaded();
    }

    public void clickResetFilters() {
        wait.until(ExpectedConditions.elementToBeClickable(RESET_FILTERS_BTN)).click();
        waitUntilLoaded();
    }

    public void clickExploreEventsButton() {
        wait.until(ExpectedConditions.elementToBeClickable(EXPLORE_EVENTS_BTN)).click();
    }

    public boolean isErrorBoxVisible() {
        List<WebElement> els = driver.findElements(ERROR_BOX);
        return !els.isEmpty() && els.get(0).isDisplayed();
    }

    public List<String> getEventTitlesInOrder() {
        return driver.findElements(By.cssSelector("main .divide-y a.text-base"))
                .stream()
                .map(el -> el.getText().trim())
                .toList();
    }

    public String getRowTextForEvent(String eventTitleSubstring) {
        WebElement row = wait.until(ExpectedConditions.visibilityOfElementLocated(rowLocator(eventTitleSubstring)));
        return row.getText();
    }

    public void clickViewDetailForEvent(String eventTitleSubstring) {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath(rowXpath(eventTitleSubstring) + "//button[contains(normalize-space(.), 'Xem chi tiết')]")));
        scrollTo(btn);
        btn.click();
    }

    public void clickViewEvidenceForEvent(String eventTitleSubstring) {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath(rowXpath(eventTitleSubstring) + "//button[contains(normalize-space(.), 'Xem minh chứng')]")));
        scrollTo(btn);
        btn.click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(MY_EVIDENCE_DIALOG));
    }

    public boolean waitForMyEvidenceDialogBlobImageLoaded() {
        return wait.until(d -> {
            List<WebElement> imgs = d.findElements(By.cssSelector(
                    "div[role='dialog'][aria-labelledby='my-evidence-title'] img[alt='Ảnh minh chứng của tôi']"));
            if (imgs.isEmpty()) {
                return false;
            }
            WebElement img = imgs.get(0);
            String src = img.getAttribute("src");
            Object width = ((JavascriptExecutor) d).executeScript("return arguments[0].naturalWidth || 0;", img);
            return src != null && src.startsWith("blob:") && width instanceof Number n && n.intValue() > 0;
        });
    }

    public String getMyEvidenceDialogText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(MY_EVIDENCE_DIALOG)).getText();
    }

    public void closeMyEvidenceDialog() {
        wait.until(ExpectedConditions.elementToBeClickable(MY_EVIDENCE_CLOSE_BTN)).click();
        wait.until(ExpectedConditions.invisibilityOfElementLocated(MY_EVIDENCE_DIALOG));
    }

    public void clickAppealButtonForEvent(String eventTitleSubstring) {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath(rowXpath(eventTitleSubstring) + "//button[contains(normalize-space(.), 'Gửi khiếu nại') or contains(normalize-space(.), 'Xem khiếu nại')]")));
        scrollTo(btn);
        btn.click();
    }

    public void clickQuickCancelForEvent(String eventTitleSubstring) {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath(rowXpath(eventTitleSubstring) + "//button[normalize-space(.)='Hủy đăng ký']")));
        scrollTo(btn);
        btn.click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(DIALOG));
    }

    public void confirmQuickCancelDialog() {
        wait.until(ExpectedConditions.elementToBeClickable(DIALOG_CONFIRM_CANCEL_BTN)).click();
        wait.until(ExpectedConditions.invisibilityOfElementLocated(DIALOG));
    }

    public String getStatusBannerText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(STATUS_BANNER)).getText();
    }

    public List<WebElement> findStatusBadgesWithIcons() {
        return driver.findElements(By.xpath("//main//span[contains(@class,'rounded-full') and .//svg[@aria-hidden='true']]"));
    }

    private By rowLocator(String eventTitleSubstring) {
        return By.xpath(rowXpath(eventTitleSubstring));
    }

    private String rowXpath(String eventTitleSubstring) {
        return "//main//div[contains(@class,'p-5')][.//a[contains(normalize-space(.), '" + eventTitleSubstring + "')]]";
    }

    private void scrollTo(WebElement el) {
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", el);
    }
}
