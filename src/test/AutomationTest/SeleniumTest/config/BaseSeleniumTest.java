package SeleniumTest.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInfo;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.chromium.ChromiumDriver;
import org.openqa.selenium.edge.EdgeDriver;
import org.openqa.selenium.edge.EdgeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared base class for all Java Selenium 4 + JUnit 5 UI/E2E automation tests.
 * Uses Java 21 built-in HttpClient for fast fixture seeding (zero REST Assured dependency)
 * and Selenium 4 Selenium Manager + CDP emulation for responsive viewports, geolocation & offline testing.
 */
@Tag("selenium")
public abstract class BaseSeleniumTest {

    protected static final SeleniumDbHelper DB = new SeleniumDbHelper();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    protected WebDriver driver;
    protected WebDriverWait wait;
    private final List<UUID> createdEventIds = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<Map.Entry<String, UUID>> createdAssignments = new ArrayList<>();
    private final List<String> createdDeptCodes = new ArrayList<>();
    private final List<String> createdStudentCodes = new ArrayList<>();
    private final List<Path> createdFiles = new ArrayList<>();
    private final List<Path> createdDirs = new ArrayList<>();

    @BeforeEach
    void startBrowser() {
        driver = createWebDriver();
        wait = new WebDriverWait(driver, Duration.ofSeconds(SeleniumConfig.timeoutSeconds()));
    }

    @AfterEach
    void stopBrowserAndCleanup(TestInfo testInfo) {
        try {
            if (driver != null) {
                clearGeolocation();
                setNetworkOffline(false);
                setBrowserOffline(false);
                driver.quit();
            }
        } catch (Exception ignored) {
        } finally {
            driver = null;
        }

        for (UUID eventId : createdEventIds) {
            DB.cleanupEvent(eventId);
        }
        createdEventIds.clear();

        for (Map.Entry<String, UUID> entry : createdAssignments) {
            DB.deleteClassAssignment(entry.getKey(), entry.getValue());
        }
        createdAssignments.clear();

        for (String studentCode : createdStudentCodes) {
            DB.deleteImportedStudentByStudentCode(studentCode);
        }
        createdStudentCodes.clear();

        for (UUID userId : createdUserIds) {
            DB.deleteTemporaryUser(userId);
        }
        createdUserIds.clear();

        for (String deptCode : createdDeptCodes) {
            DB.deleteImportedDepartmentByCode(deptCode);
        }
        createdDeptCodes.clear();

        for (Path path : createdFiles) {
            try {
                Files.deleteIfExists(path);
            } catch (Exception ignored) {
            }
        }
        createdFiles.clear();

        for (Path dir : createdDirs) {
            deleteDirectoryQuietly(dir);
        }
        createdDirs.clear();
    }

    protected WebDriver createWebDriver() {
        String browser = SeleniumConfig.browser();
        boolean headless = SeleniumConfig.headless();

        if ("edge".equals(browser)) {
            EdgeOptions options = new EdgeOptions();
            if (headless) {
                options.addArguments("--headless=new");
            }
            options.addArguments(
                    "--window-size=1440,900",
                    "--no-sandbox",
                    "--disable-dev-shm-usage",
                    "--lang=vi-VN"
            );
            Map<String, Object> edgePrefs = new HashMap<>();
            edgePrefs.put("profile.default_content_setting_values.media_stream_camera", 2);
            edgePrefs.put("profile.default_content_setting_values.geolocation", 1);
            options.setExperimentalOption("prefs", edgePrefs);
            return new EdgeDriver(options);
        }

        ChromeOptions options = new ChromeOptions();
        if (headless) {
            options.addArguments("--headless=new");
        }
        options.addArguments(
                "--window-size=1440,900",
                "--no-sandbox",
                "--disable-dev-shm-usage",
                "--disable-gpu",
                "--lang=vi-VN"
        );
        Map<String, Object> prefs = new HashMap<>();
        prefs.put("profile.default_content_setting_values.media_stream_camera", 2);
        prefs.put("profile.default_content_setting_values.geolocation", 1);
        options.setExperimentalOption("prefs", prefs);
        return new ChromeDriver(options);
    }

    protected void openPath(String path) {
        String normalized = path.startsWith("/") ? path : "/" + path;
        driver.get(SeleniumConfig.feBaseUrl() + normalized);
    }

    protected void waitForPath(String expectedPath) {
        wait.until(d -> {
            String url = d.getCurrentUrl();
            String pathOnly = url.replace(SeleniumConfig.feBaseUrl(), "");
            int qIdx = pathOnly.indexOf('?');
            if (qIdx >= 0) {
                pathOnly = pathOnly.substring(0, qIdx);
            }
            return expectedPath.equals(pathOnly);
        });
    }

    protected void waitForUrlContains(String fragment) {
        wait.until(d -> d.getCurrentUrl().contains(fragment));
    }

    protected String getSessionStorage(String key) {
        return (String) ((JavascriptExecutor) driver)
                .executeScript("return window.sessionStorage.getItem(arguments[0]);", key);
    }

    protected String getLocalStorage(String key) {
        return (String) ((JavascriptExecutor) driver)
                .executeScript("return window.localStorage.getItem(arguments[0]);", key);
    }

    protected void clearBrowserStorage() {
        ((JavascriptExecutor) driver).executeScript(
                "window.sessionStorage.clear(); window.localStorage.clear();"
        );
        try {
            driver.manage().deleteAllCookies();
        } catch (Exception ignored) {
        }
    }

    protected void setViewport(int width, int height, boolean mobile) {
        if (driver instanceof ChromiumDriver chromiumDriver) {
            Map<String, Object> metrics = new HashMap<>();
            metrics.put("width", width);
            metrics.put("height", height);
            metrics.put("deviceScaleFactor", mobile ? 2 : 1);
            metrics.put("mobile", mobile);
            chromiumDriver.executeCdpCommand("Emulation.setDeviceMetricsOverride", metrics);
        } else {
            driver.manage().window().setSize(new Dimension(width, height));
        }
    }

    protected void resetViewport() {
        if (driver instanceof ChromiumDriver chromiumDriver) {
            chromiumDriver.executeCdpCommand("Emulation.clearDeviceMetricsOverride", Map.of());
        }
        driver.manage().window().setSize(new Dimension(1440, 900));
    }

    protected boolean hasHorizontalOverflow() {
        Object result = ((JavascriptExecutor) driver).executeScript(
                "return document.documentElement.scrollWidth > (window.innerWidth + 2);"
        );
        return Boolean.TRUE.equals(result);
    }

    protected void setNetworkOffline(boolean offline) {
        if (driver instanceof ChromiumDriver chromiumDriver) {
            try {
                chromiumDriver.executeCdpCommand("Network.enable", Map.of());
                chromiumDriver.executeCdpCommand("Network.setBlockedURLs", Map.of(
                        "urls", offline ? List.of("*/api/*") : List.of()
                ));
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Emulates true browser offline/online state via Chrome DevTools Protocol so navigator.onLine
     * and window online/offline events fire accurately for offline queue E2E tests.
     */
    protected void setBrowserOffline(boolean offline) {
        if (driver instanceof ChromiumDriver chromiumDriver) {
            try {
                chromiumDriver.executeCdpCommand("Network.enable", Map.of());
                Map<String, Object> params = new HashMap<>();
                params.put("offline", offline);
                params.put("latency", 0);
                params.put("downloadThroughput", -1);
                params.put("uploadThroughput", -1);
                chromiumDriver.executeCdpCommand("Network.emulateNetworkConditions", params);
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Creates a temporary download directory, tracks it for recursive cleanup in @AfterEach,
     * and configures Chrome DevTools Protocol Browser.setDownloadBehavior to save downloads there.
     */
    protected Path configureTempDownloadDirectory() {
        if (!(driver instanceof ChromiumDriver chromiumDriver)) {
            throw new IllegalStateException("CDP download directory requires a Chromium-based WebDriver.");
        }
        try {
            Path tempDir = Files.createTempDirectory("qnu-e2e-downloads-");
            createdDirs.add(tempDir);
            chromiumDriver.executeCdpCommand("Browser.setDownloadBehavior", Map.of(
                    "behavior", "allow",
                    "downloadPath", tempDir.toAbsolutePath().toString(),
                    "eventsEnabled", false
            ));
            return tempDir;
        } catch (IOException ex) {
            throw new RuntimeException("Failed to create temp download directory", ex);
        }
    }

    private void deleteDirectoryQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (var stream = Files.walk(dir)) {
            stream.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception ignored) {
                }
            });
        } catch (Exception ignored) {
        }
    }

    /**
     * Grants geolocation permission for FE origin and overrides browser coordinates via Chrome DevTools Protocol.
     */
    protected void setGeolocation(double latitude, double longitude, double accuracyMeters) {
        if (driver instanceof ChromiumDriver chromiumDriver) {
            try {
                chromiumDriver.executeCdpCommand("Browser.grantPermissions", Map.of(
                        "origin", SeleniumConfig.feBaseUrl(),
                        "permissions", List.of("geolocation")
                ));
            } catch (Exception ignored) {
            }
            Map<String, Object> params = new HashMap<>();
            params.put("latitude", latitude);
            params.put("longitude", longitude);
            params.put("accuracy", accuracyMeters);
            chromiumDriver.executeCdpCommand("Emulation.setGeolocationOverride", params);
        }
    }

    protected void clearGeolocation() {
        if (driver instanceof ChromiumDriver chromiumDriver) {
            try {
                chromiumDriver.executeCdpCommand("Emulation.clearGeolocationOverride", Map.of());
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Writes a valid JPEG stub image into APP_STORAGE_EVIDENCE_DIR and tracks it for @AfterEach deletion.
     */
    protected int provisionEvidenceStubFile(String storageKey) {
        try {
            byte[] jpeg = SeleniumTestDataFactory.createValidJpegBytes(48, 48);
            Path dir = SeleniumConfig.evidenceDir();
            Files.createDirectories(dir);
            Path target = dir.resolve(storageKey);
            Files.write(target, jpeg);
            trackFileForCleanup(target);
            return jpeg.length;
        } catch (IOException ex) {
            throw new RuntimeException("Failed to provision evidence stub file: " + storageKey, ex);
        }
    }

    protected Path createTempUploadFile(String prefix, String suffix, byte[] content) {
        Path file = SeleniumTestDataFactory.writeTempFile(prefix, suffix, content);
        trackFileForCleanup(file);
        return file;
    }

    protected Path captureScreenshot(String filePrefix) {
        try {
            Path dir = SeleniumConfig.screenshotDir();
            Files.createDirectories(dir);
            byte[] png = ((TakesScreenshot) driver).getScreenshotAs(OutputType.BYTES);
            Path target = dir.resolve(filePrefix + "_" + System.currentTimeMillis() + ".png");
            Files.write(target, png);
            return target;
        } catch (Exception ignored) {
            return null;
        }
    }

    protected void trackEventForCleanup(String eventId) {
        if (eventId != null && !eventId.isBlank()) {
            createdEventIds.add(UUID.fromString(eventId));
        }
    }

    protected void trackUserForCleanup(UUID userId) {
        if (userId != null) {
            createdUserIds.add(userId);
        }
    }

    protected void trackClassAssignmentForCleanup(String type, UUID assignmentId) {
        if (assignmentId != null) {
            createdAssignments.add(Map.entry(type, assignmentId));
        }
    }

    protected void trackDeptCodeForCleanup(String deptCode) {
        if (deptCode != null && !deptCode.isBlank()) {
            createdDeptCodes.add(deptCode);
        }
    }

    protected void trackStudentCodeForCleanup(String studentCode) {
        if (studentCode != null && !studentCode.isBlank()) {
            createdStudentCodes.add(studentCode);
        }
    }

    protected void trackFileForCleanup(Path file) {
        if (file != null) {
            createdFiles.add(file);
        }
    }

    // -------------------------------------------------------------------------
    // Built-in JDK HttpClient fixture helpers (Arrange step for Selenium UI)
    // -------------------------------------------------------------------------

    protected String apiLogin(String loginId, String password) {
        JsonNode body = sendJson("POST", "/api/v1/auth/login", null, null,
                Map.of("loginId", loginId, "password", password), 200);
        return body.path("accessToken").asText();
    }

    protected String apiLogin(String loginId) {
        return apiLogin(loginId, SeleniumConfig.demoPassword());
    }

    protected String apiCreateDraftEvent(String ownerToken, Map<String, Object> payload) {
        JsonNode body = sendJson("POST", "/api/v1/events", ownerToken, null, payload, 201);
        String eventId = body.path("id").asText();
        trackEventForCleanup(eventId);
        return eventId;
    }

    protected String apiCreateAndPublishEvent(String ownerToken, Map<String, Object> payload) {
        String eventId = apiCreateDraftEvent(ownerToken, payload);
        JsonNode preview = sendJson("GET", "/api/v1/events/" + eventId + "/preview", ownerToken, null, null, 200);
        int previewVersion = preview.path("previewVersion").asInt();
        sendJson("POST", "/api/v1/events/" + eventId + "/publish", ownerToken, null,
                Map.of("confirm", true, "previewVersion", previewVersion), 200);
        return eventId;
    }

    protected void apiRegisterStudent(String studentToken, String eventId) {
        apiRegisterStudentResponse(studentToken, eventId);
    }

    protected JsonNode apiRegisterStudentResponse(String studentToken, String eventId) {
        return sendJson("POST", "/api/v1/events/" + eventId + "/registrations",
                studentToken, UUID.randomUUID().toString(), null, 201);
    }

    protected JsonNode apiCancelRegistration(String studentToken, String eventId) {
        return sendJson("DELETE", "/api/v1/events/" + eventId + "/registrations/me",
                studentToken, UUID.randomUUID().toString(), null, 200);
    }

    protected JsonNode apiUpdateEventState(String ownerToken, String eventId, String action) {
        return sendJson("PATCH", "/api/v1/events/" + eventId + "/state",
                ownerToken, null, Map.of("action", action), 200);
    }

    protected JsonNode apiCancelEvent(String ownerToken, String eventId, String reason) {
        return sendJson("POST", "/api/v1/events/" + eventId + "/cancel",
                ownerToken, null, Map.of("reason", reason), 200);
    }

    protected String apiFetchQrToken(String ownerToken, String eventId) {
        JsonNode body = sendJson("GET", "/api/v1/events/" + eventId + "/qr", ownerToken, null, null, 200);
        return body.path("token").asText();
    }

    protected void apiCheckInStudent(String studentToken, String eventId, String qrToken) {
        sendJson("POST", "/api/v1/events/" + eventId + "/attendance/qr", studentToken,
                UUID.randomUUID().toString(), Map.of("token", qrToken), 200);
    }

    protected JsonNode apiSubmitAppeal(
            String studentToken,
            String eventId,
            String category,
            String reason,
            String attendanceId
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("category", category);
        body.put("reason", reason);
        if (attendanceId != null && !attendanceId.isBlank()) {
            body.put("attendanceId", attendanceId);
        }
        return sendJson("POST", "/api/v1/events/" + eventId + "/appeals", studentToken, null, body, 201);
    }

    protected JsonNode apiDecideAppeal(
            String reviewerToken,
            String roleSegment,
            String appealId,
            String decision,
            String note
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("decision", decision);
        if (note != null && !note.isBlank()) {
            body.put("note", note);
        }
        return sendJson("POST", "/api/v1/" + roleSegment + "/appeals/" + appealId + "/decide",
                reviewerToken, null, body, 200);
    }

    protected JsonNode sendJson(
            String method,
            String path,
            String bearerToken,
            String idempotencyKey,
            Object payload,
            int expectedStatus
    ) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(SeleniumConfig.apiBaseUrl() + path))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json");
            if (bearerToken != null) {
                builder.header("Authorization", "Bearer " + bearerToken);
            }
            if (idempotencyKey != null) {
                builder.header("Idempotency-Key", idempotencyKey);
            }
            if (payload != null) {
                String json = JSON.writeValueAsString(payload);
                builder.header("Content-Type", "application/json; charset=UTF-8");
                builder.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            } else if ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method) || "DELETE".equals(method)) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                builder.GET();
            }

            HttpResponse<String> response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != expectedStatus) {
                throw new IllegalStateException("Fixture API " + method + " " + path
                        + " expected HTTP " + expectedStatus + " but got " + response.statusCode()
                        + ": " + response.body());
            }
            return response.body() == null || response.body().isBlank()
                    ? JSON.createObjectNode()
                    : JSON.readTree(response.body());
        } catch (Exception ex) {
            throw new RuntimeException("Fixture API call failed: " + method + " " + path, ex);
        }
    }
}
