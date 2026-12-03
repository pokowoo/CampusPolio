package com.campuspolio.domain.project.service;

import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectFile;
import com.campuspolio.domain.project.repository.ProjectFileRepository;
import com.campuspolio.domain.project.validator.ProjectFileValidator;
import com.campuspolio.global.exception.CustomException;
import com.campuspolio.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 정책: 파일은 S3 key로 저장하고, 응답할 때만 presigned URL(5분)로 변환한다.
 *
 * FE는 업로드 응답의 fileUrl이나 조회 응답의 thumbnailUrl을 그대로 thumbnail로 보내면 되고,
 * 서버가 그 URL에서 S3 key를 꺼내 저장한다. (URL을 그대로 저장하면 5분 뒤 이미지가 깨짐)
 */
@Component
@RequiredArgsConstructor
public class ProjectThumbnailResolver {

    private final S3Uploader s3Uploader;
    private final ProjectFileRepository projectFileRepository;
    private final ProjectFileValidator projectFileValidator;

    /**
     * 요청의 thumbnail → DB에 저장할 S3 key
     * 이 프로젝트에 업로드된(삭제되지 않은) 이미지 파일만 썸네일로 허용한다.
     */
    public String toStoredKey(Project project, String thumbnail) {
        return toStoredKey(project, thumbnail, false);
    }

    /**
     * @param allowDeletedImage true면(Draft 저장) 이 프로젝트에 올렸다가 삭제한 이미지는
     *                          거부하지 않고 썸네일을 비운다(null).
     *                          발행·발행된 프로젝트 수정에서는 지금처럼 400.
     */
    public String toStoredKey(Project project, String thumbnail, boolean allowDeletedImage) {

        if (thumbnail == null || thumbnail.isBlank()) {
            return null;
        }

        String key = s3Uploader.extractKey(thumbnail.strip());

        if (key == null
                || !key.startsWith(S3Uploader.projectKeyPrefix(project.getId()))) {
            throw new CustomException(ErrorCode.PROJECT_THUMBNAIL_INVALID);
        }

        if (allowDeletedImage
                && projectFileRepository.existsByProjectAndS3KeyAndDeletedAtIsNotNull(project, key)) {
            return null;
        }

        ProjectFile file = projectFileRepository
                .findByProjectAndS3KeyAndDeletedAtIsNull(project, key)
                .orElseThrow(() ->
                        new CustomException(ErrorCode.PROJECT_THUMBNAIL_INVALID)
                );

        if (!projectFileValidator.isImage(file)) {
            throw new CustomException(ErrorCode.PROJECT_THUMBNAIL_INVALID);
        }

        return key;
    }

    /**
     * 프로젝트에 저장된 thumbnail → 응답용 URL
     * 이 프로젝트의 이미지 key(또는 예전에 저장된 우리 버킷 URL)는 새 presigned URL로 바꾼다.
     * 다른 프로젝트·이미지가 아닌 파일의 key는 다시 서명하지 않는다
     * (예전에 임의 문자열로 저장된 값이 다른 파일을 영구 노출하지 않도록).
     */
    public String toUrl(Project project) {

        String storedThumbnail = project.getThumbnail();

        if (storedThumbnail == null || storedThumbnail.isBlank()) {
            return null;
        }

        String key = s3Uploader.extractKey(storedThumbnail);

        if (key == null || !key.startsWith(S3Uploader.PROJECT_KEY_ROOT)) {
            // 우리 S3 파일이 아닌 예전 값은 그대로 돌려준다
            return storedThumbnail;
        }

        if (!key.startsWith(S3Uploader.projectKeyPrefix(project.getId()))
                || !projectFileValidator.isImageName(key)) {
            return null;
        }

        // 삭제된 파일이면 열리지 않는(404) URL 대신 null
        if (projectFileRepository
                .findByProjectAndS3KeyAndDeletedAtIsNull(project, key)
                .isEmpty()) {
            return null;
        }

        return s3Uploader.getPresignedUrl(key);
    }
}
