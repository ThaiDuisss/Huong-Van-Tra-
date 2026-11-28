package org.hvtra.fileservice.service;

import io.minio.MinioClient;
import io.minio.RemoveObjectArgs;
import org.hvtra.commonservice.common_core.exception.AppException;
import org.hvtra.fileservice.config.FileBucketResolver;
import org.hvtra.fileservice.config.MinioProperties;
import org.hvtra.fileservice.model.entity.FileMetadata;
import org.hvtra.fileservice.model.entity.FileReferences;
import org.hvtra.fileservice.model.enums.FilePurpose;
import org.hvtra.fileservice.model.enums.FileStatus;
import org.hvtra.fileservice.model.enums.FileVisibility;
import org.hvtra.fileservice.model.request.InitUploadRequest;
import org.hvtra.fileservice.model.response.FileInfoResponse;
import org.hvtra.fileservice.model.response.FilePageResponse;
import org.hvtra.fileservice.model.response.InitUploadResponse;
import org.hvtra.fileservice.repository.FileMetadataRepository;
import org.hvtra.fileservice.repository.FileReferenceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** An integration application can only work on the files it uploaded itself. */
@ExtendWith(MockitoExtension.class)
@DisplayName("FileService Unit Tests - integration application files")
class FileServiceApplicationTest {

    @Mock
    private MinioClient minio;

    @Mock
    private FileMetadataRepository files;

    @Mock
    private FileReferenceRepository references;

    private final UUID app = UUID.fromString("550e8400-e29b-41d4-a716-446655440010");
    private final UUID otherApp = UUID.fromString("550e8400-e29b-41d4-a716-446655440011");
    private FileService service;

    @BeforeEach
    void setUp() {
        MinioProperties properties = new MinioProperties();
        properties.setPublicEndpoint("http://cdn.fixture");
        properties.getBuckets().setPublicBucket("fixture-public");
        properties.getBuckets().setPrivateBucket("fixture-private");
        properties.setPresignedUploadExpirySeconds(120);
        properties.setPresignedDownloadExpirySeconds(60);
        service = new FileService(minio, properties, new FileBucketResolver(properties), files, references);
    }

    @Nested
    @DisplayName("initUpload tests")
    class InitUploadTests {

        @Test
        @DisplayName("initUpload by an application stores a private file owned by the application whatever the request says")
        void initUpload_WhenApplicationFile_ShouldBePrivateAndOwnedByApplication() throws Exception {
            when(minio.getPresignedObjectUrl(any())).thenReturn("http://minio/upload");

            InitUploadResponse response = service.initUpload(upload(FilePurpose.APPLICATION_FILE, otherApp), app, true);

            ArgumentCaptor<FileMetadata> saved = ArgumentCaptor.forClass(FileMetadata.class);
            verify(files).save(saved.capture());
            assertEquals(app, saved.getValue().getOwnerId());
            assertEquals(FileService.APPLICATION_OWNER_TYPE, saved.getValue().getOwnerType());
            assertEquals(FileStatus.PENDING, saved.getValue().getStatus());
            assertEquals(FileVisibility.PRIVATE, response.visibility());
            assertEquals("fixture-private", response.bucket());
            assertNull(response.publicUrl());
            assertTrue(response.objectKey().matches("^applications/" + app + "/[0-9a-f-]{36}\\.pdf$"));
            assertEquals(120, response.expiresInSeconds());
        }

        @Test
        @DisplayName("initUpload rejects business purposes for an application with code 7011")
        void initUpload_WhenApplicationUploadsBusinessPurpose_ShouldThrowAppException() {
            AppException error = assertThrows(AppException.class,
                    () -> service.initUpload(upload(FilePurpose.PRODUCT_IMAGE, null), app, true));

            assertEquals(7011, error.getCode());
            assertEquals("Integrated applications can only upload APPLICATION_FILE", error.getMessage());
            verifyNoInteractions(files, minio);
        }

        @Test
        @DisplayName("initUpload rejects APPLICATION_FILE for a staff user with code 7011")
        void initUpload_WhenUserUploadsApplicationFile_ShouldThrowAppException() {
            AppException error = assertThrows(AppException.class,
                    () -> service.initUpload(upload(FilePurpose.APPLICATION_FILE, null), app, false));

            assertEquals(7011, error.getCode());
            assertEquals("APPLICATION_FILE is reserved for integrated applications", error.getMessage());
            verifyNoInteractions(files, minio);
        }

        @Test
        @DisplayName("initUpload by an application still validates size before the purpose rule")
        void initUpload_WhenApplicationFileEmpty_ShouldThrowFileIsEmpty() {
            InitUploadRequest empty = new InitUploadRequest("hop-dong.pdf", "application/pdf", 0L,
                    FilePurpose.APPLICATION_FILE, null, null, null);

            assertEquals(7004, assertThrows(AppException.class, () -> service.initUpload(empty, app, true)).getCode());
            verifyNoInteractions(files, minio);
        }

        @Test
        @DisplayName("legacy two-argument initUpload behaves as a staff user and refuses APPLICATION_FILE")
        void initUpload_WhenLegacyOverload_ShouldActAsUser() {
            assertEquals(7011, assertThrows(AppException.class,
                    () -> service.initUpload(upload(FilePurpose.APPLICATION_FILE, null), app)).getCode());
        }
    }

    @Nested
    @DisplayName("getFile tests")
    class GetFileTests {

        @Test
        @DisplayName("getFile returns the caller's own private file")
        void getFile_WhenOwnPrivateFile_ShouldReturnInfo() {
            FileMetadata mine = file(app, FileVisibility.PRIVATE);
            when(files.findById(mine.getId())).thenReturn(Optional.of(mine));

            FileInfoResponse info = service.getFile(mine.getId(), app);

            assertEquals(mine.getId(), info.fileId());
            assertEquals("hop-dong.pdf", info.originalFilename());
            assertEquals(FileService.APPLICATION_OWNER_TYPE, info.ownerType());
        }

        @Test
        @DisplayName("getFile hides a private file of another owner as File not found (7000)")
        void getFile_WhenOtherOwnersPrivateFile_ShouldThrowNotFound() {
            FileMetadata theirs = file(otherApp, FileVisibility.PRIVATE);
            when(files.findById(theirs.getId())).thenReturn(Optional.of(theirs));

            AppException error = assertThrows(AppException.class, () -> service.getFile(theirs.getId(), app));

            assertEquals(7000, error.getCode());
            assertEquals("File not found", error.getMessage());
        }

        @Test
        @DisplayName("getFile returns a public file of another owner")
        void getFile_WhenOtherOwnersPublicFile_ShouldReturnInfo() {
            FileMetadata banner = file(otherApp, FileVisibility.PUBLIC);
            when(files.findById(banner.getId())).thenReturn(Optional.of(banner));

            assertEquals(banner.getId(), service.getFile(banner.getId(), app).fileId());
        }

        @Test
        @DisplayName("getFile treats soft-deleted and unknown files as File not found (7000)")
        void getFile_WhenDeletedOrUnknown_ShouldThrowNotFound() {
            FileMetadata deleted = file(app, FileVisibility.PRIVATE);
            deleted.setIsDeleted(true);
            UUID unknown = UUID.fromString("00000000-0000-0000-0000-000000000000");
            when(files.findById(deleted.getId())).thenReturn(Optional.of(deleted));
            when(files.findById(unknown)).thenReturn(Optional.empty());

            assertEquals(7000, assertThrows(AppException.class, () -> service.getFile(deleted.getId(), app)).getCode());
            assertEquals(7000, assertThrows(AppException.class, () -> service.getFile(unknown, app)).getCode());
        }
    }

    @Nested
    @DisplayName("listOwnFiles tests")
    class ListOwnFilesTests {

        @Test
        @DisplayName("listOwnFiles only queries the caller's files, newest first")
        void listOwnFiles_WhenCalled_ShouldQueryOwnerSortedByCreatedAtDesc() {
            FileMetadata mine = file(app, FileVisibility.PRIVATE);
            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            when(files.searchOwned(eq(app), isNull(), eq(FilePurpose.APPLICATION_FILE), isNull(), pageable.capture()))
                    .thenAnswer(invocation -> new PageImpl<>(List.of(mine), invocation.getArgument(4), 1));

            FilePageResponse page = service.listOwnFiles(app, null, FilePurpose.APPLICATION_FILE, null, 0, 20);

            assertEquals(Sort.by(Sort.Direction.DESC, "createdAt"), pageable.getValue().getSort());
            assertEquals(20, pageable.getValue().getPageSize());
            assertEquals(1, page.totalElements());
            assertEquals(1, page.totalPages());
            assertEquals(mine.getId(), page.content().get(0).fileId());
        }

        @Test
        @DisplayName("listOwnFiles caps the page size at 100")
        void listOwnFiles_WhenSizeAboveMax_ShouldCapAt100() {
            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            when(files.searchOwned(eq(app), isNull(), isNull(), isNull(), pageable.capture()))
                    .thenAnswer(invocation -> new PageImpl<>(List.of(), invocation.getArgument(4), 0));

            service.listOwnFiles(app, null, null, null, 0, 5000);

            assertEquals(100, pageable.getValue().getPageSize());
        }

        @Test
        @DisplayName("listOwnFiles raises size 0 to 1 and a negative page to 0")
        void listOwnFiles_WhenSizeZeroAndPageNegative_ShouldClampToFirstPageOfOne() {
            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            when(files.searchOwned(eq(app), isNull(), isNull(), eq(FileStatus.ACTIVE), pageable.capture()))
                    .thenAnswer(invocation -> new PageImpl<>(List.of(), invocation.getArgument(4), 0));

            FilePageResponse page = service.listOwnFiles(app, null, null, FileStatus.ACTIVE, -3, 0);

            assertEquals(1, pageable.getValue().getPageSize());
            assertEquals(0, pageable.getValue().getPageNumber());
            assertTrue(page.content().isEmpty());
        }
    }

    @Nested
    @DisplayName("deleteFile tests")
    class DeleteFileTests {

        @Test
        @DisplayName("deleteFile soft-deletes the caller's own file and removes the object from MinIO")
        void deleteFile_WhenOwnUnattachedFile_ShouldSoftDeleteAndRemoveObject() throws Exception {
            FileMetadata mine = file(app, FileVisibility.PRIVATE);
            when(files.findForUpdate(mine.getId())).thenReturn(Optional.of(mine));
            when(references.findByFile_IdAndIsDeletedFalse(mine.getId())).thenReturn(List.of());

            service.deleteFile(mine.getId(), app);

            assertTrue(mine.getIsDeleted());
            assertEquals(FileStatus.DELETED, mine.getStatus());
            verify(files).save(mine);
            ArgumentCaptor<RemoveObjectArgs> removed = ArgumentCaptor.forClass(RemoveObjectArgs.class);
            verify(minio).removeObject(removed.capture());
            assertEquals("fixture-private", removed.getValue().bucket());
            assertEquals("applications/x/y.pdf", removed.getValue().object());
        }

        @Test
        @DisplayName("deleteFile keeps the soft delete when MinIO removal fails")
        void deleteFile_WhenMinioRemovalFails_ShouldStillSoftDelete() throws Exception {
            FileMetadata mine = file(app, FileVisibility.PRIVATE);
            when(files.findForUpdate(mine.getId())).thenReturn(Optional.of(mine));
            when(references.findByFile_IdAndIsDeletedFalse(mine.getId())).thenReturn(List.of());
            doThrow(new IllegalStateException("Synthetic storage outage")).when(minio).removeObject(any());

            service.deleteFile(mine.getId(), app);

            assertTrue(mine.getIsDeleted());
            verify(files).save(mine);
        }

        @Test
        @DisplayName("deleteFile hides another owner's file as File not found (7000)")
        void deleteFile_WhenOtherOwner_ShouldThrowNotFound() throws Exception {
            FileMetadata theirs = file(otherApp, FileVisibility.PRIVATE);
            when(files.findForUpdate(theirs.getId())).thenReturn(Optional.of(theirs));

            assertEquals(7000, assertThrows(AppException.class, () -> service.deleteFile(theirs.getId(), app)).getCode());
            assertFalse(Boolean.TRUE.equals(theirs.getIsDeleted()));
            verify(files, never()).save(any());
            verify(minio, never()).removeObject(any());
        }

        @Test
        @DisplayName("deleteFile refuses a file attached to a business document with code 7012")
        void deleteFile_WhenAttached_ShouldThrowAppException() throws Exception {
            FileMetadata attached = file(app, FileVisibility.PRIVATE);
            when(files.findForUpdate(attached.getId())).thenReturn(Optional.of(attached));
            when(references.findByFile_IdAndIsDeletedFalse(attached.getId()))
                    .thenReturn(List.of(mock(FileReferences.class)));

            AppException error = assertThrows(AppException.class, () -> service.deleteFile(attached.getId(), app));

            assertEquals(7012, error.getCode());
            assertEquals("File is attached to a business document and cannot be deleted", error.getMessage());
            verify(files, never()).save(any());
            verify(minio, never()).removeObject(any());
        }

        @Test
        @DisplayName("deleteFile treats an already deleted or unknown file as File not found (7000)")
        void deleteFile_WhenAlreadyDeletedOrUnknown_ShouldThrowNotFound() {
            FileMetadata deleted = file(app, FileVisibility.PRIVATE);
            deleted.setIsDeleted(true);
            UUID unknown = UUID.fromString("00000000-0000-0000-0000-000000000000");
            when(files.findForUpdate(deleted.getId())).thenReturn(Optional.of(deleted));
            when(files.findForUpdate(unknown)).thenReturn(Optional.empty());

            assertEquals(7000, assertThrows(AppException.class, () -> service.deleteFile(deleted.getId(), app)).getCode());
            assertEquals(7000, assertThrows(AppException.class, () -> service.deleteFile(unknown, app)).getCode());
        }
    }

    private static InitUploadRequest upload(FilePurpose purpose, UUID ownerId) {
        return new InitUploadRequest("hop-dong.pdf", "application/pdf", 100L, purpose, "SPOOFED", ownerId, null);
    }

    private static FileMetadata file(UUID owner, FileVisibility visibility) {
        return FileMetadata.builder().id(UUID.randomUUID()).ownerId(owner).ownerType(FileService.APPLICATION_OWNER_TYPE)
                .purpose(FilePurpose.APPLICATION_FILE).visibility(visibility).status(FileStatus.ACTIVE)
                .sizeBytes(100L).contentType("application/pdf").originalFilename("hop-dong.pdf").extension("pdf")
                .bucket("fixture-private").objectKey("applications/x/y.pdf").build();
    }
}
