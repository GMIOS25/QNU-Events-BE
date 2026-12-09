package vn.edu.qnu.events.importer;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import vn.edu.qnu.events.auth.AuthService;
import vn.edu.qnu.events.auth.LoginRequest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.hikari.maximum-pool-size=5"
)
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StudentImportMultipartLimitIT {

    private static final int OVER_10MB_BYTES = 10 * 1024 * 1024 + 1024;

    @LocalServerPort
    private int port;

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    @DisplayName("Real Tomcat rejects >10MB student import upload with HTTP 413 FILE_TOO_LARGE before controller invocation")
    void realTomcatReturns413FileTooLargeWhenUploadExceedsMaxFileSize() throws Exception {
        String adminToken = authService.login(new LoginRequest("admin01", "Demo@12345")).accessToken();
        int usersBefore = jdbcClient.sql("SELECT COUNT(*) FROM app_user").query(Integer.class).single();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .build();

        // Sanity check: small valid dryRun request hits StudentImportController on real Tomcat and returns 200
        byte[] smallCsv = "StudentID,StudentName,ClassStudentName\n4651050001,Võ Hoài An,NON_EXISTENT_CLASS\n"
                .getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> smallResponse = sendMultipart(
                client,
                adminToken,
                "real-tomcat-sanity-trace",
                "small.csv",
                smallCsv,
                true
        );
        assertThat(smallResponse.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(smallResponse.body(), "$.entityType")).isEqualTo("STUDENT");
        assertThat((Boolean) JsonPath.read(smallResponse.body(), "$.dryRun")).isTrue();

        // Oversized upload (> 10MB max-file-size, < 12MB max-request-size) triggers DispatcherServlet.checkMultipart()
        byte[] oversizedCsv = new byte[OVER_10MB_BYTES];
        Arrays.fill(oversizedCsv, (byte) 'a');
        byte[] csvPrefix = "StudentID,StudentName,ClassStudentName\n".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(csvPrefix, 0, oversizedCsv, 0, csvPrefix.length);

        HttpResponse<String> oversizedResponse = sendMultipart(
                client,
                adminToken,
                "real-tomcat-413-trace",
                "oversized.csv",
                oversizedCsv,
                false
        );

        assertThat(oversizedResponse.statusCode()).isEqualTo(413);
        String body = oversizedResponse.body();
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("FILE_TOO_LARGE");
        assertThat((String) JsonPath.read(body, "$.message")).isEqualTo("Kích thước tệp vượt quá giới hạn 10MB.");
        assertThat((String) JsonPath.read(body, "$.traceId")).isEqualTo("real-tomcat-413-trace");
        assertThat((String) JsonPath.read(body, "$.timestamp")).isNotBlank();

        int usersAfter = jdbcClient.sql("SELECT COUNT(*) FROM app_user").query(Integer.class).single();
        assertThat(usersAfter).isEqualTo(usersBefore);
    }

    private HttpResponse<String> sendMultipart(
            HttpClient client,
            String bearerToken,
            String traceId,
            String filename,
            byte[] fileBytes,
            boolean dryRun
    ) throws IOException, InterruptedException {
        String boundary = "----QnuImportBoundary" + System.nanoTime();
        byte[] body = buildMultipartBody(boundary, filename, fileBytes);
        String url = "http://localhost:" + port + "/api/v1/admin/imports/students?dryRun=" + dryRun;

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken)
                .header("X-Request-Id", traceId)
                .header(HttpHeaders.CONTENT_TYPE, "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();

        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static byte[] buildMultipartBody(String boundary, String filename, byte[] fileBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String partHeader = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: text/csv\r\n\r\n";
        out.write(partHeader.getBytes(StandardCharsets.UTF_8));
        out.write(fileBytes);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }
}
