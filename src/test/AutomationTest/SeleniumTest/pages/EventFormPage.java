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
 * Page Object for EventFormPage (/events/new and /events/:id/edit), updated for Sprint 2
 * activity categories select, optional metadata, GPS configuration, offline sync, and PoolEditor.
 */
public class EventFormPage {

    private static final By HEADING = By.cssSelector("main h1");
    private static final By ERROR_BANNER = By.cssSelector("main div[role='alert']");
    private static final By DESCRIPTION_TEXTAREA = By.xpath("//label[contains(normalize-space(.), 'Mô tả sự kiện')]/following-sibling::textarea");
    private static final By PARTICIPATION_CONDITIONS_TEXTAREA = By.id("event-participation-conditions");
    private static final By ACTIVITY_TYPE_SELECT = By.id("event-activity-type");
    private static final By ALLOW_OFFLINE_SYNC_CHECKBOX = By.id("event-allow-offline-sync");
    private static final By SELECT_ALL_CLASSES_BTN = By.xpath("//button[contains(normalize-space(.), 'Chọn tất cả các lớp')]");
    private static final By SUBMIT_BTN = By.cssSelector("main form button[type='submit']");
    private static final By CLASS_SECTION_HEADING = By.xpath("//h2[contains(normalize-space(.), 'Lớp đối tượng được mời tham gia')]");
    private static final By CLASS_CHECKBOXES = By.xpath(
            "//h2[contains(normalize-space(.), 'Lớp đối tượng được mời tham gia')]/parent::div/following-sibling::div//input[@type='checkbox']");
    private static final By ADD_POOL_BTN = By.xpath("//main//button[contains(normalize-space(.), 'Thêm pool')]");
    private static final By GPS_CONFIG_SECTION = By.cssSelector("[data-testid='gps-config-section']");

    private final WebDriver driver;
    private final WebDriverWait wait;

    public EventFormPage(WebDriver driver, WebDriverWait wait) {
        this.driver = driver;
        this.wait = wait;
    }

    public EventFormPage openCreate() {
        driver.get(SeleniumConfig.feBaseUrl() + "/events/new");
        wait.until(ExpectedConditions.visibilityOfElementLocated(HEADING));
        wait.until(ExpectedConditions.presenceOfElementLocated(CLASS_CHECKBOXES));
        return this;
    }

    public EventFormPage openEdit(String eventId) {
        driver.get(SeleniumConfig.feBaseUrl() + "/events/" + eventId + "/edit");
        wait.until(ExpectedConditions.visibilityOfElementLocated(HEADING));
        wait.until(d -> !getInputByLabel("Tiêu đề sự kiện").getAttribute("value").isBlank());
        return this;
    }

    public String getHeading() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(HEADING)).getText();
    }

    public EventFormPage setTitle(String title) {
        setTextInput(getInputByLabel("Tiêu đề sự kiện"), title);
        return this;
    }

    public EventFormPage setDescription(String description) {
        WebElement ta = wait.until(ExpectedConditions.visibilityOfElementLocated(DESCRIPTION_TEXTAREA));
        clearWithKeys(ta);
        if (description != null && !description.isEmpty()) {
            ta.sendKeys(description);
        }
        return this;
    }

    public EventFormPage setLocation(String location) {
        setTextInput(getInputByLabel("Địa điểm tổ chức"), location);
        return this;
    }

    public EventFormPage setQuotaTotal(int quota) {
        setControlledInputValue(getInputByLabel("Chỉ tiêu số lượng tham gia"), String.valueOf(quota));
        return this;
    }

    public EventFormPage setBannerUrl(String bannerUrl) {
        setTextInput(getInputByLabel("Đường dẫn banner"), bannerUrl);
        return this;
    }

    public EventFormPage setOrganizerUnit(String organizerUnit) {
        setTextInput(getInputByLabel("Đơn vị tổ chức"), organizerUnit);
        return this;
    }

    public EventFormPage setParticipationFee(String fee) {
        setTextInput(getInputByLabel("Phí tham gia"), fee);
        return this;
    }

    public EventFormPage setParticipationConditions(String conditions) {
        WebElement ta = wait.until(ExpectedConditions.visibilityOfElementLocated(PARTICIPATION_CONDITIONS_TEXTAREA));
        clearWithKeys(ta);
        if (conditions != null && !conditions.isEmpty()) {
            ta.sendKeys(conditions);
        }
        return this;
    }

    public EventFormPage setStartAt(String localDateTimeIso) {
        setControlledInputValue(getInputByLabel("Thời gian bắt đầu sự kiện"), localDateTimeIso);
        return this;
    }

    public EventFormPage setEndAt(String localDateTimeIso) {
        setControlledInputValue(getInputByLabel("Thời gian kết thúc sự kiện"), localDateTimeIso);
        return this;
    }

    public EventFormPage setRegistrationDeadline(String localDateTimeIso) {
        setControlledInputValue(getInputByLabel("Hạn chót sinh viên đăng ký giữ chỗ"), localDateTimeIso);
        return this;
    }

    public EventFormPage setAttendanceOpenAt(String localDateTimeIso) {
        setControlledInputValue(getInputByLabel("Mở cửa sổ điểm danh"), localDateTimeIso);
        return this;
    }

    public EventFormPage setAttendanceCloseAt(String localDateTimeIso) {
        setControlledInputValue(getInputByLabel("Đóng cửa sổ điểm danh"), localDateTimeIso);
        return this;
    }

    public EventFormPage setEvidenceDeadline(String localDateTimeIso) {
        setControlledInputValue(getInputByLabel("Hạn nộp minh chứng"), localDateTimeIso);
        return this;
    }

    public EventFormPage selectAttendanceMethod(String method) {
        WebElement radio = wait.until(ExpectedConditions.presenceOfElementLocated(
                By.cssSelector("input[name='attendanceMethod'][value='" + method + "']")));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", radio);
        if (!radio.isSelected()) {
            radio.click();
        }
        if ("GPS".equals(method)) {
            wait.until(ExpectedConditions.visibilityOfElementLocated(GPS_CONFIG_SECTION));
        }
        return this;
    }

    public EventFormPage setGpsConfig(double lat, double lng, int radiusMeters) {
        wait.until(ExpectedConditions.visibilityOfElementLocated(GPS_CONFIG_SECTION));
        setControlledInputValue(getInputByLabel("Vĩ độ tâm"), String.valueOf(lat));
        setControlledInputValue(getInputByLabel("Kinh độ tâm"), String.valueOf(lng));
        setControlledInputValue(getInputByLabel("Bán kính cho phép"), String.valueOf(radiusMeters));
        return this;
    }

    public EventFormPage setAllowOfflineSync(boolean allow) {
        WebElement checkbox = wait.until(ExpectedConditions.presenceOfElementLocated(ALLOW_OFFLINE_SYNC_CHECKBOX));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", checkbox);
        if (checkbox.isSelected() != allow) {
            checkbox.click();
        }
        return this;
    }

    public EventFormPage setActivityType(String activityType) {
        WebElement selectEl = wait.until(ExpectedConditions.visibilityOfElementLocated(ACTIVITY_TYPE_SELECT));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", selectEl);
        new Select(selectEl).selectByValue(activityType);
        return this;
    }

    public List<String> getActivityTypeOptions() {
        WebElement selectEl = wait.until(ExpectedConditions.visibilityOfElementLocated(ACTIVITY_TYPE_SELECT));
        return new Select(selectEl).getOptions().stream().map(WebElement::getText).toList();
    }

    public EventFormPage setActivityPoints(int points) {
        setControlledInputValue(getInputByLabel("Điểm rèn luyện cộng thêm"), String.valueOf(points));
        return this;
    }

    public EventFormPage toggleClassByCode(String classCode) {
        WebElement checkbox = wait.until(ExpectedConditions.presenceOfElementLocated(
                By.xpath("//h2[contains(normalize-space(.), 'Lớp đối tượng được mời tham gia')]/parent::div/following-sibling::div"
                        + "//label[contains(normalize-space(.), '" + classCode + "')]//input[@type='checkbox']")));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", checkbox);
        checkbox.click();
        return this;
    }

    public EventFormPage clickSelectAllClasses() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(SELECT_ALL_CLASSES_BTN));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", btn);
        btn.click();
        return this;
    }

    public String getClassSectionHeadingText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(CLASS_SECTION_HEADING)).getText();
    }

    public List<WebElement> getAllClassCheckboxes() {
        return driver.findElements(CLASS_CHECKBOXES);
    }

    public long getSelectedClassCount() {
        return getAllClassCheckboxes().stream().filter(WebElement::isSelected).count();
    }

    public EventFormPage addAndConfigurePool(
            int oneBasedIndex,
            String scopeType,
            String scopeRef,
            int capacity,
            int priority,
            boolean isMandatory,
            boolean allowOverflow
    ) {
        WebElement addBtn = wait.until(ExpectedConditions.elementToBeClickable(ADD_POOL_BTN));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", addBtn);
        addBtn.click();

        WebElement group = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.xpath("//div[@role='group'][.//h3[normalize-space(.)='Pool " + oneBasedIndex + "']]")));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", group);

        WebElement scopeSelect = group.findElement(By.xpath(".//label[normalize-space(.)='Phạm vi']/following-sibling::select"));
        new Select(scopeSelect).selectByValue(scopeType);

        if ("LOP".equals(scopeType)) {
            WebElement classSelect = group.findElement(By.xpath(".//label[normalize-space(.)='Lớp']/following-sibling::select"));
            new Select(classSelect).selectByValue(scopeRef);
        } else if (!"ALL".equals(scopeType) && scopeRef != null) {
            WebElement refInput = group.findElement(By.xpath(".//input[@maxlength='100']"));
            setTextInput(refInput, scopeRef);
        }

        WebElement capacityInput = group.findElement(By.xpath(".//label[contains(normalize-space(.), 'Sức chứa')]/following-sibling::input"));
        setControlledInputValue(capacityInput, String.valueOf(capacity));

        WebElement priorityInput = group.findElement(By.xpath(".//label[contains(normalize-space(.), 'Thứ tự ưu tiên')]/following-sibling::input"));
        setControlledInputValue(priorityInput, String.valueOf(priority));

        if (isMandatory) {
            WebElement cb = group.findElement(By.xpath(".//label[contains(normalize-space(.), 'Pool bắt buộc')]//input[@type='checkbox']"));
            if (!cb.isSelected()) {
                cb.click();
            }
        }
        if (allowOverflow) {
            WebElement cb = group.findElement(By.xpath(".//label[contains(normalize-space(.), 'Cho phép mượn chỗ')]//input[@type='checkbox']"));
            if (!cb.isSelected()) {
                cb.click();
            }
        }
        return this;
    }

    public String getStartAtValue() {
        return getInputByLabel("Thời gian bắt đầu sự kiện").getAttribute("value");
    }

    /**
     * Disables native HTML5 form constraint validation briefly when testing custom React validation errors.
     */
    public void disableHtml5Validation() {
        ((JavascriptExecutor) driver).executeScript(
                "document.querySelector('main form')?.setAttribute('novalidate', 'true');"
        );
    }

    public void clickSubmit() {
        WebElement btn = wait.until(ExpectedConditions.elementToBeClickable(SUBMIT_BTN));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", btn);
        btn.click();
    }

    public String getErrorBannerText() {
        return wait.until(ExpectedConditions.visibilityOfElementLocated(ERROR_BANNER)).getText();
    }

    private WebElement getInputByLabel(String labelPart) {
        WebElement input = wait.until(ExpectedConditions.visibilityOfElementLocated(
                By.xpath("//label[contains(normalize-space(.), '" + labelPart + "')]/following-sibling::input")));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'});", input);
        return input;
    }

    private void setTextInput(WebElement input, String value) {
        clearWithKeys(input);
        if (value != null && !value.isEmpty()) {
            input.sendKeys(value);
        }
    }

    private void clearWithKeys(WebElement element) {
        element.click();
        element.sendKeys(Keys.chord(Keys.CONTROL, "a"));
        element.sendKeys(Keys.BACK_SPACE);
    }

    private void setControlledInputValue(WebElement input, String value) {
        ((JavascriptExecutor) driver).executeScript("""
                const el = arguments[0];
                const val = arguments[1];
                const proto = window.HTMLInputElement.prototype;
                const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
                setter.call(el, val);
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
                """, input, value);
    }
}
