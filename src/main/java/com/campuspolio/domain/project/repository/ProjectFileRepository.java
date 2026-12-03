package com.campuspolio.domain.project.repository;

import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectFile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProjectFileRepository
        extends JpaRepository<ProjectFile, Long> {

    List<ProjectFile> findAllByProjectAndDeletedAtIsNull(
            Project project
    );

    Optional<ProjectFile> findByIdAndDeletedAtIsNull(
            Long fileId
    );

    Optional<ProjectFile> findByProjectAndS3KeyAndDeletedAtIsNull(
            Project project,
            String s3Key
    );

    // 이 프로젝트에 올렸다가 삭제한 파일인지 (Draft 저장 시 남은 참조 허용 판단용)
    boolean existsByProjectAndS3KeyAndDeletedAtIsNotNull(
            Project project,
            String s3Key
    );
}