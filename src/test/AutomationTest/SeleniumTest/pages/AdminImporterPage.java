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
 * Page Object for AdminImporterPage (/admin/imports — SYSTEM_ADMIN, QE-104 & QE-62).
 */
public class AdminImporterPage {

    private static final By PAGE_HEADING = By.cssSelector("main h1");
    private static final By TAB_CATALOGS = By.id("importer-tab-catalogs");
    private static final By TAB_STUDENTS = By.id("importer-tab-students");
    private static final By CATALOG_FILE_INPUT = By.cssSelector("[data-testid='catalog-file-input']");
    private static final By STUDENT_FILE_INPUT = By.cssSelector("[data-testid='student-file-input']");
    private static final By DOWNLOAD_CSV_TEMPLATE_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Tải mẫu CSV')]");
    private static final By DOWNLOAD_XLSX_TEMPLATE_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Tải mẫu Excel (.xlsx)')]");
    private static final By DRY_RUN_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Kiểm tra & Xem trước')]");
    private static final By COMMIT_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Xác nhận nhập dữ liệu')]");
    private static final By REPORT_PANEL = By.cssSelector("[data-testid='import-report-panel']");
    private static final By MODE_BANNER = By.cssSelector("[data-testid='import-mode-banner']");
    private static final By METRIC_TOTAL_ROWS = By.cssSelector("[data-testid='metric-total-rows']");
    private static final By METRIC_CREATED = By.cssSelector("[data-testid='metric-created']");
    private static final By METRIC_ISSUES = By.cssSelector("[data-testid='metric-issues']");
    private static final By ISSUES_SEARCH_INPUT = By.cssSelector("input[aria-label='Tìm kiếm lỗi và cảnh báo']");
    private static final By ISSUES_TABLE = By.cssSelector("[data-testid='import-report-panel'] table");
    private static final By POST_COMMIT_SECURITY_NOTICE = By.cssSelector("[data-testid='post-commit-security-notice']");
    private static final By DIALOG = By.cssSelector("div[role='dialog']");
    private static final By DIALOG_CONFIRM_IMPORT_BTN = By.xpath("//div[@role='dialog']//button[normalize-space(.)='Tiếp tục nhập']");

    private final WebDriver driver;
    private final WebDriverWait wait;

    public AdminImporterPage(WebDriver driver, WebDriverWait wait) {
        this.driver = driver;
        this.wait = wait;
    }

    public AdminImporterPage open() {
        driver.get(SeleniumConfig.feBaseUrl() + "/admin/imports");
        wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING));
        return this;
    }

    public AdminImporterPage openStudentsTab() {
        driver.get(SeleniumConfig.feBaseUrl() + "/admin/imports?tab=students");
        wait.until(ExpectedConditions.visibilityOfElementLocated(STUDENT_FILE_INPUT));
        return this;
    }

    public String getHeading() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING)).getText();
    }

    public AdminImporterPage switchToCatalogsTab() {
        WebElement tab = wait.until(ExpectedConditions.elementToBeClickable(TAB_CATALOGS));
        scrollTo(tab);
        tab.click();
        wait.until(ExpectedConditions.presenceOfElementLocated(CATALOG_FILE_INPUT));
        return this;
    }

    public AdminImporterPage switchToStudentsTab() {
        WebElement tab = wait.until(ExpectedConditions.elementToBeClickable(TAB_STUDENTS));
        scrollTo(tab);
        tab.click();
        wait.until(ExpectedConditions.presenceOfElementLocated(STUDENT_FILE_INPUT));
        return this;
    }

    public AdminImporterPage selectCatalogStep(String stepKey) {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(
                By.cssSelector("[data-testid='catalog-step-" + stepKey + "']")));
        btn.click();
        return this;
    }

    public void clickDownloadCsvTemplate() {
        wait.until(ExpectedConditions.elementToBeClickable(DOWNLOAD_CSV_TEMPLATE_BTN)).click();
    }

    public void clickDownloadXlsxTemplate() {
        wait.until(ExpectedConditions.elementToBeClickable(DOWNLOAD_XLSX_TEMPLATE_BTN)).click();
    }

    public void selectCatalogFile(Path csvFile) {
        WebElement input = wait.until(ExpectedConditions.presenceOfElementLocated(CATALOG_FILE_INPUT));
        scrollTo(input);
        input.sendKeys(csvFile.toAbsolutePath().toString());
    }

    public void selectStudentFile(Path csvFile) {
        WebElement input = wait.until(ExpectedConditions.presenceOfElementLocated(STUDENT_FILE_INPUT));
        scrollTo(input);
        input.sendKeys(csvFile.toAbsolutePath().toString());
    }

    public void clickDryRunPreview() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(DRY_RUN_BTN));
        scrollTo(btn);
        btn.click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(REPORT_PANEL));
    }

    public void clickConfirmCommit(boolean expectDialog) {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(COMMIT_BTN));
        scrollTo(btn);
        btn.click();
        if (expectDialog) {
            wait.until(ExpectedConditions.visibilityOfElementLocated(DIALOG));
            wait.until(ExpectedConditions.elementToBeClickable(DIALOG_CONFIRM_IMPORT_BTN)).click();
            wait.until(ExpectedConditions.invisibilityOfElementLocated(DIALOG));
        }
    }

    public String getModeBannerText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(MODE_BANNER)).getText();
    }

    public String getMetricTotalRowsText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(METRIC_TOTAL_ROWS)).getText();
    }

    public String getMetricCreatedText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(METRIC_CREATED)).getText();
    }

    public String getMetricIssuesText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(METRIC_ISSUES)).getText();
    }

    public void clickIssueFilterButton(String labelPrefix) {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//section[@data-testid='import-report-panel']//div[@role='group']//button[starts-with(normalize-space(.), '" + labelPrefix + "')]")));
        scrollTo(btn);
        btn.click();
    }

    public void searchIssues(String query) {
        WebElement input = wait.until(ExpectedConditions.visibilityOfElementLocated(ISSUES_SEARCH_INPUT));
        scrollTo(input);
        input.click();
        input.sendKeys(Keys.chord(Keys.CONTROL, "a"));
        input.sendKeys(Keys.BACK_SPACE);
        if (query != null && !query.isEmpty()) {
            input.sendKeys(query);
        }
    }

    public String getIssuesTableText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(ISSUES_TABLE)).getText();
    }

    public boolean isPostCommitSecurityNoticeVisible() {
        List<WebElement> els = driver.findElements(POST_COMMIT_SECURITY_NOTICE);
        return !els.isEmpty() && els.get(0).isDisplayed();
    }

    public String getBodyText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(By.tagName("body"))).getText();
    }

    private void scrollTo(WebElement el) {
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", el);
    }
}
