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
 * Page Object for ClassAssignmentsPage (/admin/assignments — SYSTEM_ADMIN, QE-103).
 */
public class AdminAssignmentsPage {

    private static final By PAGE_HEADING = By.cssSelector("main h1");
    private static final By LOADING_LIST = By.xpath("//main//*[contains(text(), 'Đang tải danh sách phân công')]");
    private static final By TAB_BCS = By.id("assignment-tab-bcs");
    private static final By TAB_ADVISOR = By.id("assignment-tab-advisor");
    private static final By USER_ID_INPUT = By.xpath("//main//form//label[contains(normalize-space(.), 'Mã người dùng')]/following-sibling::input");
    private static final By ASSIGN_CLASS_SELECT = By.id("assignment-class");
    private static final By ASSIGN_SUBMIT_BTN = By.cssSelector("main form button[type='submit']");
    private static final By FILTER_CLASS_SELECT = By.id("filter-class");
    private static final By RESET_FILTER_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Đặt lại')]");
    private static final By DIALOG = By.cssSelector("div[role='dialog']");
    private static final By DIALOG_CONFIRM_REVOKE_BTN = By.xpath("//div[@role='dialog']//button[normalize-space(.)='Thu hồi']");

    private final WebDriver driver;
    private final WebDriverWait wait;

    public AdminAssignmentsPage(WebDriver driver, WebDriverWait wait) {
        this.driver = driver;
        this.wait = wait;
    }

    public AdminAssignmentsPage open() {
        driver.get(SeleniumConfig.feBaseUrl() + "/admin/assignments");
        waitUntilLoaded();
        return this;
    }

    public AdminAssignmentsPage waitUntilLoaded() {
        wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING));
        wait.until(ExpectedConditions.invisibilityOfElementLocated(LOADING_LIST));
        return this;
    }

    public String getHeading() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(PAGE_HEADING)).getText();
    }

    public AdminAssignmentsPage selectBcsTab() {
        wait.until(ExpectedConditions.elementToBeClickable(TAB_BCS)).click();
        waitUntilLoaded();
        return this;
    }

    public AdminAssignmentsPage selectAdvisorTab() {
        wait.until(ExpectedConditions.elementToBeClickable(TAB_ADVISOR)).click();
        waitUntilLoaded();
        return this;
    }

    public void assignUserToClass(String userIdUuid, String classId) {
        WebElement input = wait.until(ExpectedConditions.visibilityOfElementLocated(USER_ID_INPUT));
        input.click();
        input.sendKeys(Keys.chord(Keys.CONTROL, "a"));
        input.sendKeys(Keys.BACK_SPACE);
        input.sendKeys(userIdUuid);

        WebElement classSelect = wait.until(ExpectedConditions.visibilityOfElementLocated(ASSIGN_CLASS_SELECT));
        wait.until(d -> new Select(classSelect).getOptions().stream().anyMatch(o -> classId.equals(o.getAttribute("value"))));
        new Select(classSelect).selectByValue(classId);

        wait.until(ExpectedConditions.elementToBeClickable(ASSIGN_SUBMIT_BTN)).click();
    }

    public AdminAssignmentsPage filterByClassId(String classId) {
        WebElement filterSelect = wait.until(ExpectedConditions.visibilityOfElementLocated(FILTER_CLASS_SELECT));
        wait.until(d -> new Select(filterSelect).getOptions().stream().anyMatch(o -> classId.equals(o.getAttribute("value"))));
        new Select(filterSelect).selectByValue(classId);
        waitUntilLoaded();
        return this;
    }

    public AdminAssignmentsPage resetClassFilter() {
        wait.until(ExpectedConditions.elementToBeClickable(RESET_FILTER_BTN)).click();
        waitUntilLoaded();
        return this;
    }

    public boolean hasAssignmentRowForUser(String fullUserUuid) {
        List<WebElement> cells = driver.findElements(By.cssSelector("main table td[title='" + fullUserUuid + "']"));
        return !cells.isEmpty() && cells.get(0).isDisplayed();
    }

    public void waitForAssignmentRowVisible(String fullUserUuid) {
        wait.until(d -> hasAssignmentRowForUser(fullUserUuid));
    }

    public void revokeAssignmentForUser(String fullUserUuid) {
        WebElement revokeBtn = wait.until(ExpectedConditions.elementToBeClickable(
                By.xpath("//main//table//tr[.//td[@title='" + fullUserUuid + "']]//button[contains(normalize-space(.), 'Thu hồi')]")));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", revokeBtn);
        revokeBtn.click();
        wait.until(ExpectedConditions.visibilityOfElementLocated(DIALOG));
        wait.until(ExpectedConditions.elementToBeClickable(DIALOG_CONFIRM_REVOKE_BTN)).click();
        wait.until(ExpectedConditions.invisibilityOfElementLocated(DIALOG));
    }

    public void waitForAssignmentRowGone(String fullUserUuid) {
        wait.until(d -> !hasAssignmentRowForUser(fullUserUuid));
    }
}
