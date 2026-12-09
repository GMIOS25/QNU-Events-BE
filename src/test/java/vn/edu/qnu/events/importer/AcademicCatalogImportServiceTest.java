package vn.edu.qnu.events.importer;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.edu.qnu.events.audit.AuditService;
import vn.edu.qnu.events.common.ApiException;
import vn.edu.qnu.events.common.ErrorCode;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.ClassRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.DeptRef;
import vn.edu.qnu.events.importer.AcademicCatalogReferenceData.SpecRef;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AcademicCatalogImportServiceTest {

    private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000099");
    private static final Instant FIXED_NOW = Instant.parse("2026-12-06T08:00:00Z");

    @Mock
    private AcademicCatalogImportRepository catalogRepository;

    @Mock
    private AuditService auditService;

    private final StudentFileParser fileParser = new StudentFileParser();
    private final AcademicCatalogTemplateGenerator templateGenerator = new AcademicCatalogTemplateGenerator();

    private AcademicCatalogImportService service() {
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
        return new AcademicCatalogImportService(
                fileParser,
                new DepartmentImportValidator(),
                new SpecializationImportValidator(),
                new IntakeProgramImportValidator(),
                new ClassImportValidator(),
                catalogRepository,
                templateGenerator,
                auditService,
                txManager,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Templates generate UTF-8 BOM CSV and Text-formatted XLSX for all 4 catalog types")
    void templatesGenerateValidCsvAndXlsxForAllCatalogs() throws IOException {
        AcademicCatalogImportService svc = service();

        for (CatalogEntityType type : CatalogEntityType.values()) {
            byte[] csvBytes = svc.generateTemplate(type, "csv");
            assertThat(csvBytes[0]).isEqualTo((byte) 0xEF);
            assertThat(csvBytes[1]).isEqualTo((byte) 0xBB);
            assertThat(csvBytes[2]).isEqualTo((byte) 0xBF);

            ParsedTable csvTable = fileParser.parse(
                    new MockMultipartFile("file", type.getTemplateFilePrefix() + ".csv", "text/csv", csvBytes),
                    type.getPreferredSheetNames()
            );
            assertThat(csvTable.rows()).hasSize(1);

            byte[] xlsxBytes = svc.generateTemplate(type, "xlsx");
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
                Sheet sheet = wb.getSheet(type.getPreferredSheetNames().getFirst());
                assertThat(sheet).isNotNull();
                int codeCol = type == CatalogEntityType.CLASS ? 3 : 0;
                assertThat(sheet.getRow(1).getCell(codeCol).getCellStyle().getDataFormatString()).isEqualTo("@");
            }
            ParsedTable xlsxTable = fileParser.parse(
                    new MockMultipartFile(
                            "file",
                            type.getTemplateFilePrefix() + ".xlsx",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            xlsxBytes
                    ),
                    type.getPreferredSheetNames()
            );
            assertThat(xlsxTable.rows()).hasSize(1);
        }

        assertThatThrownBy(() -> svc.generateTemplate(CatalogEntityType.DEPARTMENT, "pdf"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("dryRun=true computes report with 0 repository mutations and 0 audit writes")
    void dryRunSkipsRepositoryPersistAndAudit() {
        authenticateAs("SYSTEM_ADMIN");
        when(catalogRepository.loadReferenceData()).thenReturn(AcademicCatalogReferenceData.empty());

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "departments.csv",
                "text/csv",
                "DepartmentCode,DepartmentName\n000,Trường Đại học Quy Nhơn\n".getBytes(StandardCharsets.UTF_8)
        );

        ImportReport report = service().importDepartments(file, "UPSERT", true, "trace-dry-run");

        assertThat(report.entityType()).isEqualTo("DEPARTMENT");
        assertThat(report.dryRun()).isTrue();
        assertThat(report.summary().createdCount()).isEqualTo(1);
        assertThat(report.summary().errorCount()).isZero();
        verify(catalogRepository).loadReferenceData();
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("Commit with allowHierarchyChange=true persists changes and writes CATALOG_IMPORT_BATCH + ORG_HIERARCHY_CHANGE audits")
    void commitHierarchyChangeWritesBothAudits() {
        authenticateAs("SYSTEM_ADMIN");
        UUID dept105Id = UUID.fromString("24d2865f-ad8b-4c86-8a70-745045a98fbc");
        UUID dept201Id = UUID.fromString("d0f597d3-f893-4967-b2da-70be84945ea7");
        UUID spec105Id = UUID.fromString("0d03377f-f79f-4f20-840e-ef1390b4dd40");
        UUID spec101Id = UUID.fromString("97668d0c-7ebb-4a79-885b-3c064831d570");
        UUID classId = UUID.fromString("915d2d89-8562-500a-a0ab-7a4d0bc27601");

        DeptRef dept105 = new DeptRef(dept105Id, "105", "Khoa CNTT", "[105] Khoa CNTT", null, true);
        DeptRef dept201 = new DeptRef(dept201Id, "201", "Khoa Sư phạm", "[201] Khoa Sư phạm", null, true);
        SpecRef spec101 = new SpecRef(spec101Id, "101", "Sư phạm Toán học", "SPT", null, dept201Id, null, null, true);
        ClassRef existingClass = new ClassRef(
                classId, "K46_105_E", "Công nghệ thông tin 46E", "Khoa CNTT",
                (short) 2023, dept105Id, spec105Id
        );

        AcademicCatalogReferenceData refData = new AcademicCatalogReferenceData(
                Map.of(dept105Id, dept105, dept201Id, dept201),
                Map.of("105", dept105, "201", dept201),
                Map.of(),
                Map.of(spec101Id, spec101),
                Map.of("101", spec101),
                Map.of(), Map.of(),
                Map.of(classId, existingClass),
                Map.of("k46_105_e", existingClass),
                Map.of("công nghệ thông tin 46e", existingClass),
                Set.of(),
                Set.of(classId)
        );
        when(catalogRepository.loadReferenceData()).thenReturn(refData);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "classes.csv",
                "text/csv",
                "ClassCode,ClassStudentName,DepartmentCode,SpecializationCode,IntakeNo\nK46_105_E,Công nghệ thông tin 46E,201,101,46\n"
                        .getBytes(StandardCharsets.UTF_8)
        );

        ImportReport report = service().importClasses(file, "UPSERT", false, true, "trace-hier");

        assertThat(report.entityType()).isEqualTo("CLASS");
        assertThat(report.summary().updatedCount()).isEqualTo(1);
        verify(catalogRepository).persistClasses(any(), eq(FIXED_NOW));
        verify(auditService).record(
                eq(ADMIN_ID), eq("SYSTEM_ADMIN"), eq("CATALOG_IMPORT_BATCH"),
                eq("CATALOG_IMPORT"), any(), eq("SUCCESS"), isNull(), anyMap(), eq("trace-hier")
        );
        verify(auditService).record(
                eq(ADMIN_ID), eq("SYSTEM_ADMIN"), eq("ORG_HIERARCHY_CHANGE"),
                eq("CLASS"), eq(classId.toString()), eq("SUCCESS"), isNull(), anyMap(), eq("trace-hier")
        );
    }

    @Test
    @DisplayName("Service rejects non-SYSTEM_ADMIN caller with FORBIDDEN")
    void rejectsNonAdminCaller() {
        authenticateAs("EVENT_OWNER");
        MockMultipartFile file = new MockMultipartFile(
                "file", "departments.csv", "text/csv", "DepartmentCode,DepartmentName\n105,CNTT\n".getBytes(StandardCharsets.UTF_8)
        );

        assertThatThrownBy(() -> service().importDepartments(file, "UPSERT", true, "trace-403"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verifyNoInteractions(catalogRepository, auditService);
    }

    private static void authenticateAs(String role) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .subject(ADMIN_ID.toString())
                .claim("roles", List.of(role))
                .build();
        var auth = new UsernamePasswordAuthenticationToken(
                jwt,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
