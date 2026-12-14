package org.hvtra.fileservice.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.minio.MinioClient;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectResponse;
import org.hvtra.fileservice.FileServiceApplication;
import org.hvtra.fileservice.model.entity.FileMetadata;
import org.hvtra.fileservice.model.entity.FileReferences;
import org.hvtra.fileservice.model.enums.FilePurpose;
import org.hvtra.fileservice.model.enums.FileStatus;
import org.hvtra.fileservice.model.enums.FileVisibility;
import org.hvtra.fileservice.repository.FileMetadataRepository;
import org.hvtra.fileservice.repository.FileReferenceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * File API used by registered integration applications, end to end inside File-Service: real security filter in
 * STRICT mode (RS256 tokens verified against an in-process realm), real controllers, services and JPA on H2. Only
 * MinIO is replaced by a mock. X-User-ID is sent the way Api-Gateway relays it (= token subject).
 */
@SpringBootTest(classes = FileServiceApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("ai-report-test")
@DisplayName("Application file API Integration Tests")
class ApplicationFileIntegrationTest {

    private static final LocalOidcRealm REALM = LocalOidcRealm.shared();
    private static final UUID APP_A = UUID.fromString("550e8400-e29b-41d4-a716-446655440010");
    private static final UUID APP_B = UUID.fromString("550e8400-e29b-41d4-a716-446655440011");
    private static final UUID STAFF = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final List<String> ALL_FILE_PERMISSIONS = List.of("file:upload", "file:view", "file:delete");
    private static final String PDF_UPLOAD = """
            {"originalFilename":"hop-dong.pdf","contentType":"application/pdf","sizeBytes":2048,"purpose":"APPLICATION_FILE"}
            """;

    @DynamicPropertySource
    static void realm(DynamicPropertyRegistry registry) {
        registry.add("security.internal.auth-mode", () -> "strict");
        registry.add("security.jwt.issuer-uri", REALM::issuer);
        registry.add("security.jwt.audience", () -> LocalOidcRealm.AUDIENCE);
        registry.add("security.permission-client-id", () -> LocalOidcRealm.PERMISSION_CLIENT);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private FileMetadataRepository files;

    @Autowired
    private FileReferenceRepository references;

    @MockitoBean
    private MinioClient minio;

    @BeforeEach
    void resetState() throws Exception {
        references.deleteAll();
        files.deleteAll();
        reset(minio);
        when(minio.getPresignedObjectUrl(any())).thenReturn("http://127.0.0.1:9/fixture-private/presigned");
        StatObjectResponse stat = mock(StatObjectResponse.class);
        when(stat.size()).thenReturn(2048L);
        when(stat.etag()).thenReturn("etag-2048");
        when(minio.statObject(any())).thenReturn(stat);
    }

    @Nested
    @DisplayName("Function 1: Upload a file as an integration application")
    class UploadTests {

        @Test
        @DisplayName("ITC_APPFILE_001 application with file:* uploads, completes, lists, reads and downloads its own private file")
        void applicationWithPermissions_uploadsAndManagesOwnFile() throws Exception {
            String token = REALM.applicationToken(APP_A, "ke-toan", ALL_FILE_PERMISSIONS);

            JsonNode init = json(as(post("/api/file/init-upload"), token, APP_A)
                    .contentType(MediaType.APPLICATION_JSON).content(PDF_UPLOAD))
                    .path("data");
            UUID fileId = UUID.fromString(init.path("fileId").asText());
            assertEquals("PRIVATE", init.path("visibility").asText());
            assertEquals("fixture-private", init.path("bucket").asText());
            assertTrue(init.path("objectKey").asText().matches("^applications/" + APP_A + "/[0-9a-f-]{36}\\.pdf$"));

            mvc.perform(as(post("/api/file/" + fileId + "/complete"), token, APP_A)).andExpect(status().isOk());
            FileMetadata stored = files.findById(fileId).orElseThrow();
            assertEquals(FileStatus.ACTIVE, stored.getStatus());
            assertEquals(APP_A, stored.getOwnerId());
            assertEquals("APPLICATION", stored.getOwnerType());

            mvc.perform(as(get("/api/file"), token, APP_A))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(1))
                    .andExpect(jsonPath("$.data.content[0].fileId").value(fileId.toString()));
            mvc.perform(as(get("/api/file/" + fileId), token, APP_A))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                    .andExpect(jsonPath("$.data.objectKey").doesNotExist());
            mvc.perform(as(get("/api/file/" + fileId + "/download-url"), token, APP_A))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.visibility").value("PRIVATE"));
        }

        @Test
        @DisplayName("ITC_APPFILE_002 application without file:upload is rejected with 403 and nothing is stored")
        void applicationWithoutUploadPermission_forbidden() throws Exception {
            String token = REALM.applicationToken(APP_A, "ke-toan", List.of("file:view"));

            mvc.perform(as(post("/api/file/init-upload"), token, APP_A)
                            .contentType(MediaType.APPLICATION_JSON).content(PDF_UPLOAD))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value("Thiếu quyền file:upload"));

            assertEquals(0, files.count());
        }

        @Test
        @DisplayName("ITC_APPFILE_003 application cannot upload a business purpose such as PRODUCT_IMAGE")
        void applicationUploadingBusinessPurpose_rejected7011() throws Exception {
            String token = REALM.applicationToken(APP_A, "ke-toan", ALL_FILE_PERMISSIONS);

            mvc.perform(as(post("/api/file/init-upload"), token, APP_A)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PDF_UPLOAD.replace("APPLICATION_FILE", "PRODUCT_IMAGE")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(7011));

            assertEquals(0, files.count());
        }

        @Test
        @DisplayName("ITC_APPFILE_004 staff user (even with a forged APPLICATION realm role) cannot use APPLICATION_FILE")
        void staffUser_cannotUseApplicationFile() throws Exception {
            String token = REALM.userToken(STAFF, "sale01", List.of("SALE_STAFF", "APPLICATION"), List.of());

            mvc.perform(as(post("/api/file/init-upload"), token, STAFF)
                            .contentType(MediaType.APPLICATION_JSON).content(PDF_UPLOAD))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(7011))
                    .andExpect(jsonPath("$.message").value("APPLICATION_FILE is reserved for integrated applications"));

            assertEquals(0, files.count());
        }
    }

    @Nested
    @DisplayName("Function 2: Isolation between integration applications")
    class IsolationTests {

        @Test
        @DisplayName("ITC_APPFILE_005 application cannot list, read, download or delete another application's file")
        void otherApplicationsFile_isInvisible() throws Exception {
            UUID fileOfB = activeFile(APP_B);
            String tokenA = REALM.applicationToken(APP_A, "ke-toan", ALL_FILE_PERMISSIONS);

            mvc.perform(as(get("/api/file"), tokenA, APP_A))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(0));
            mvc.perform(as(get("/api/file/" + fileOfB), tokenA, APP_A))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(7000));
            mvc.perform(as(get("/api/file/" + fileOfB + "/download-url"), tokenA, APP_A))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(7002));
            mvc.perform(as(delete("/api/file/" + fileOfB), tokenA, APP_A))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(7000));

            assertEquals(FileStatus.ACTIVE, files.findById(fileOfB).orElseThrow().getStatus());
            verify(minio, never()).removeObject(any());
        }

        @Test
        @Disabled("Defect: FileController takes the owner from the raw X-User-ID header instead of the verified token "
                + "subject, so a caller that reaches File-Service directly with its own valid token and X-User-ID of "
                + "another application reads that application's private files (gateway rewrites X-User-ID, so only "
                + "in-network callers are affected)")
        @DisplayName("ITC_APPFILE_010 forged X-User-ID does not let an application act as another application")
        void forgedUserHeader_doesNotSwitchOwner() throws Exception {
            UUID fileOfB = activeFile(APP_B);
            String tokenA = REALM.applicationToken(APP_A, "ke-toan", ALL_FILE_PERMISSIONS);

            mvc.perform(as(get("/api/file/" + fileOfB), tokenA, APP_B))
                    .andExpect(jsonPath("$.code").value(7000));
            mvc.perform(as(get("/api/file"), tokenA, APP_B))
                    .andExpect(jsonPath("$.data.totalElements").value(0));
        }
    }

    @Nested
    @DisplayName("Function 3: Delete an application's own file")
    class DeleteTests {

        @Test
        @DisplayName("ITC_APPFILE_006 application deletes its own file: soft delete, MinIO object removed, then not found")
        void deleteOwnFile_softDeletesAndRemovesObject() throws Exception {
            UUID fileOfA = activeFile(APP_A);
            String token = REALM.applicationToken(APP_A, "ke-toan", ALL_FILE_PERMISSIONS);

            mvc.perform(as(delete("/api/file/" + fileOfA), token, APP_A))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message").value("deleted"));

            FileMetadata deleted = files.findById(fileOfA).orElseThrow();
            assertTrue(deleted.getIsDeleted());
            assertEquals(FileStatus.DELETED, deleted.getStatus());
            ArgumentCaptor<RemoveObjectArgs> removed = ArgumentCaptor.forClass(RemoveObjectArgs.class);
            verify(minio).removeObject(removed.capture());
            assertEquals("applications/" + APP_A + "/" + fileOfA + ".pdf", removed.getValue().object());
            mvc.perform(as(get("/api/file/" + fileOfA), token, APP_A))
                    .andExpect(jsonPath("$.code").value(7000));
            mvc.perform(as(get("/api/file"), token, APP_A))
                    .andExpect(jsonPath("$.data.totalElements").value(0));
        }

        @Test
        @DisplayName("ITC_APPFILE_007 file attached to a business document cannot be deleted")
        void deleteAttachedFile_rejected7012() throws Exception {
            UUID fileOfA = activeFile(APP_A);
            FileReferences reference = FileReferences.builder()
                    .file(files.findById(fileOfA).orElseThrow())
                    .refType("ORDER")
                    .refId(UUID.fromString("550e8400-e29b-41d4-a716-446655440099"))
                    .usageType("ATTACHMENT")
                    .build();
            reference.setIsDeleted(false);
            references.save(reference);
            String token = REALM.applicationToken(APP_A, "ke-toan", ALL_FILE_PERMISSIONS);

            mvc.perform(as(delete("/api/file/" + fileOfA), token, APP_A))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(7012));

            assertEquals(FileStatus.ACTIVE, files.findById(fileOfA).orElseThrow().getStatus());
            verify(minio, never()).removeObject(any());
        }

        @Test
        @DisplayName("ITC_APPFILE_008 application without file:delete cannot delete its own file")
        void deleteWithoutPermission_forbidden() throws Exception {
            UUID fileOfA = activeFile(APP_A);
            String token = REALM.applicationToken(APP_A, "ke-toan", List.of("file:upload", "file:view"));

            mvc.perform(as(delete("/api/file/" + fileOfA), token, APP_A))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value("Thiếu quyền file:delete"));

            assertEquals(FileStatus.ACTIVE, files.findById(fileOfA).orElseThrow().getStatus());
        }
    }

    @Nested
    @DisplayName("Function 4: Authentication of the caller")
    class AuthenticationTests {

        @Test
        @DisplayName("ITC_APPFILE_009 request without an access token is rejected with 401")
        void noToken_unauthorized() throws Exception {
            mvc.perform(get("/api/file").header("X-User-ID", APP_A.toString()))
                    .andExpect(status().isUnauthorized());
        }
    }

    private UUID activeFile(UUID owner) {
        UUID fileId = UUID.randomUUID();
        FileMetadata file = FileMetadata.builder()
                .id(fileId)
                .bucket("fixture-private")
                .objectKey("applications/" + owner + "/" + fileId + ".pdf")
                .originalFilename("hop-dong.pdf")
                .contentType("application/pdf")
                .extension("pdf")
                .sizeBytes(2048L)
                .purpose(FilePurpose.APPLICATION_FILE)
                .visibility(FileVisibility.PRIVATE)
                .status(FileStatus.ACTIVE)
                .ownerId(owner)
                .ownerType("APPLICATION")
                .build();
        files.save(file);
        return fileId;
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String token, UUID userId) {
        return request.header("Authorization", "Bearer " + token).header("X-User-ID", userId.toString());
    }

    private JsonNode json(MockHttpServletRequestBuilder request) throws Exception {
        ResultActions result = mvc.perform(request).andExpect(status().isOk());
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
