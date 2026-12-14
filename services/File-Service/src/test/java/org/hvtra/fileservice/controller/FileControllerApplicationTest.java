package org.hvtra.fileservice.controller;

import org.hvtra.commonservice.common_core.config.KeycloakJwtPrincipalMapper;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.fileservice.exception.GlobalException;
import org.hvtra.fileservice.model.enums.FilePurpose;
import org.hvtra.fileservice.model.enums.FileStatus;
import org.hvtra.fileservice.model.enums.FileVisibility;
import org.hvtra.fileservice.model.response.FileInfoResponse;
import org.hvtra.fileservice.model.response.FilePageResponse;
import org.hvtra.fileservice.service.FileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Integration applications need the file:* permissions; HVTra staff users are not checked against them. */
@DisplayName("FileController Unit Tests - integration application permissions")
class FileControllerApplicationTest {

    private static final KeycloakJwtPrincipalMapper MAPPER = new KeycloakJwtPrincipalMapper("hvtra-pos");
    private static final String USER_HEADER = "X-User-ID";
    private static final String CORRELATION_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    private static final String UPLOAD_BODY = """
            {"originalFilename":"hop-dong.pdf","contentType":"application/pdf","sizeBytes":10,"purpose":"APPLICATION_FILE"}
            """;

    private final UUID app = UUID.fromString("550e8400-e29b-41d4-a716-446655440010");
    private final UUID fileId = UUID.fromString("550e8400-e29b-41d4-a716-446655440020");
    private FileService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(FileService.class);
        mvc = MockMvcBuilders.standaloneSetup(new FileController(service))
                .setControllerAdvice(new GlobalException()).build();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("initUpload tests")
    class InitUploadTests {

        @Test
        @DisplayName("initUpload without file:upload returns 403 and never reaches the service")
        void initUpload_WhenApplicationWithoutFileUpload_ShouldReturn403() throws Exception {
            loginApplication(Set.of("order:view"));

            mvc.perform(post("/api/file/init-upload").header(USER_HEADER, app.toString())
                            .contentType(MediaType.APPLICATION_JSON).content(UPLOAD_BODY))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value("Thiếu quyền file:upload"));

            verify(service, never()).initUpload(any(), any(), anyBoolean());
        }

        @Test
        @DisplayName("initUpload with file:upload passes application=true to the service")
        void initUpload_WhenApplicationHasFileUpload_ShouldUploadAsApplication() throws Exception {
            loginApplication(Set.of("file:upload"));

            mvc.perform(post("/api/file/init-upload").header(USER_HEADER, app.toString())
                            .contentType(MediaType.APPLICATION_JSON).content(UPLOAD_BODY))
                    .andExpect(status().isOk());

            verify(service).initUpload(any(), eq(app), eq(true));
        }

        @Test
        @DisplayName("initUpload by a staff user passes application=false and skips file:* checks")
        void initUpload_WhenHumanUser_ShouldUploadAsUser() throws Exception {
            loginUser(Set.of("SALE_STAFF"), Set.of("order:view"));

            mvc.perform(post("/api/file/init-upload").header(USER_HEADER, app.toString())
                            .contentType(MediaType.APPLICATION_JSON).content(UPLOAD_BODY))
                    .andExpect(status().isOk());

            verify(service).initUpload(any(), eq(app), eq(false));
        }

        @Test
        @DisplayName("initUpload without any security principal treats the caller as a user (legacy header path)")
        void initUpload_WhenNoPrincipal_ShouldUploadAsUser() throws Exception {
            mvc.perform(post("/api/file/init-upload").header(USER_HEADER, app.toString())
                            .contentType(MediaType.APPLICATION_JSON).content(UPLOAD_BODY))
                    .andExpect(status().isOk());

            verify(service).initUpload(any(), eq(app), eq(false));
        }
    }

    @Nested
    @DisplayName("completeUpload and attachFile tests")
    class CompleteAndAttachTests {

        @Test
        @DisplayName("completeUpload and attachFile require file:upload for an application")
        void completeAndAttach_WhenApplicationWithoutFileUpload_ShouldReturn403() throws Exception {
            loginApplication(Set.of("file:view"));

            mvc.perform(post("/api/file/" + fileId + "/complete").header(USER_HEADER, app.toString()))
                    .andExpect(status().isForbidden());
            mvc.perform(put("/api/file/attach").header(USER_HEADER, app.toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"fieldId\":\"" + fileId + "\",\"refId\":\"" + app + "\"}"))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(service);
        }

        @Test
        @DisplayName("completeUpload with file:upload confirms the application's own file")
        void completeUpload_WhenApplicationHasFileUpload_ShouldCallService() throws Exception {
            loginApplication(Set.of("file:upload"));

            mvc.perform(post("/api/file/" + fileId + "/complete").header(USER_HEADER, app.toString()))
                    .andExpect(status().isOk());

            verify(service).completeUpload(fileId, app);
        }
    }

    @Nested
    @DisplayName("downloadUrl and getFile tests")
    class ViewTests {

        @Test
        @DisplayName("downloadUrl and getFile require file:view for an application")
        void view_WhenApplicationWithoutFileView_ShouldReturn403() throws Exception {
            loginApplication(Set.of("file:upload"));

            mvc.perform(get("/api/file/" + fileId + "/download-url").header(USER_HEADER, app.toString()))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/api/file/" + fileId).header(USER_HEADER, app.toString()))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(service);
        }

        @Test
        @DisplayName("getFile with file:view returns the file information without internal storage keys")
        void getFile_WhenApplicationHasFileView_ShouldReturnFileInfo() throws Exception {
            loginApplication(Set.of("file:view"));
            when(service.getFile(fileId, app)).thenReturn(info());

            mvc.perform(get("/api/file/" + fileId).header(USER_HEADER, app.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.fileId").value(fileId.toString()))
                    .andExpect(jsonPath("$.data.purpose").value("APPLICATION_FILE"))
                    .andExpect(jsonPath("$.data.ownerType").value("APPLICATION"))
                    .andExpect(jsonPath("$.data.objectKey").doesNotExist())
                    .andExpect(jsonPath("$.data.bucket").doesNotExist());
        }
    }

    @Nested
    @DisplayName("listOwnFiles tests")
    class ListOwnFilesTests {

        @Test
        @DisplayName("listOwnFiles without file:view returns 403")
        void listOwnFiles_WhenApplicationWithoutFileView_ShouldReturn403() throws Exception {
            loginApplication(Set.of("order:view"));

            mvc.perform(get("/api/file").header(USER_HEADER, app.toString())).andExpect(status().isForbidden());

            verify(service, never()).listOwnFiles(any(), any(), any(), any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("listOwnFiles passes filters and page parameters and defaults page=0,size=20")
        void listOwnFiles_WhenApplicationHasFileView_ShouldPassFilters() throws Exception {
            loginApplication(Set.of("file:view"));
            when(service.listOwnFiles(app, null, null, null, 0, 20))
                    .thenReturn(new FilePageResponse(List.of(info()), 0, 20, 1, 1));
            when(service.listOwnFiles(app, fileId, FilePurpose.APPLICATION_FILE, FileStatus.ACTIVE, 2, 5))
                    .thenReturn(new FilePageResponse(List.of(), 2, 5, 0, 0));

            mvc.perform(get("/api/file").header(USER_HEADER, app.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(1))
                    .andExpect(jsonPath("$.data.content[0].fileId").value(fileId.toString()));
            mvc.perform(get("/api/file").header(USER_HEADER, app.toString())
                            .param("refId", fileId.toString()).param("purpose", "APPLICATION_FILE")
                            .param("status", "ACTIVE").param("page", "2").param("size", "5"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.page").value(2));
        }

        @Test
        @DisplayName("listOwnFiles by a staff user is not checked for file:view")
        void listOwnFiles_WhenHumanUser_ShouldNotCheckFilePermissions() throws Exception {
            loginUser(Set.of("SALE_STAFF"), Set.of("order:view"));

            mvc.perform(get("/api/file").header(USER_HEADER, app.toString())).andExpect(status().isOk());
        }

        @Test
        @DisplayName("listOwnFiles without X-User-ID returns 401")
        void listOwnFiles_WhenUserHeaderMissing_ShouldReturn401() throws Exception {
            loginApplication(Set.of("file:view"));

            mvc.perform(get("/api/file")).andExpect(status().isUnauthorized());

            verifyNoInteractions(service);
        }
    }

    @Nested
    @DisplayName("deleteFile tests")
    class DeleteFileTests {

        @Test
        @DisplayName("deleteFile without file:delete returns 403")
        void deleteFile_WhenApplicationWithoutFileDelete_ShouldReturn403() throws Exception {
            loginApplication(Set.of("file:upload", "file:view"));

            mvc.perform(delete("/api/file/" + fileId).header(USER_HEADER, app.toString()))
                    .andExpect(status().isForbidden());

            verify(service, never()).deleteFile(any(), any());
        }

        @Test
        @DisplayName("deleteFile with file:delete deletes the file and returns message deleted")
        void deleteFile_WhenApplicationHasFileDelete_ShouldDelete() throws Exception {
            loginApplication(Set.of("file:delete"));

            mvc.perform(delete("/api/file/" + fileId).header(USER_HEADER, app.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message").value("deleted"));

            verify(service).deleteFile(fileId, app);
        }
    }

    private FileInfoResponse info() {
        return new FileInfoResponse(fileId, "hop-dong.pdf", "application/pdf", 10L, FilePurpose.APPLICATION_FILE,
                FileVisibility.PRIVATE, FileStatus.ACTIVE, null, FileService.APPLICATION_OWNER_TYPE, null,
                Instant.parse("2026-11-27T08:00:00Z"), Instant.parse("2026-11-27T08:00:00Z"));
    }

    private void loginApplication(Set<String> permissions) {
        login(new InternalUserPrincipal(app.toString(), "service-account-ke-toan", "",
                Set.of(KeycloakJwtPrincipalMapper.APPLICATION_ROLE), CORRELATION_ID, permissions));
    }

    private void loginUser(Set<String> roles, Set<String> permissions) {
        login(new InternalUserPrincipal(app.toString(), "sale01", "", roles, CORRELATION_ID, permissions));
    }

    private static void login(InternalUserPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, MAPPER.authorities(principal)));
    }
}
