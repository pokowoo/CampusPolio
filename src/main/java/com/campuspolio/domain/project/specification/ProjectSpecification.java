package com.campuspolio.domain.project.specification;

import com.campuspolio.domain.project.entity.Project;
import com.campuspolio.domain.project.entity.ProjectStatus;
import com.campuspolio.domain.project.entity.ProjectTag;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public class ProjectSpecification {

    public static Specification<Project> publishedOnly() {

        return (root, query, cb) -> cb.and(
                cb.equal(
                        root.get("status"),
                        ProjectStatus.PUBLISHED
                ),
                cb.isTrue(
                        root.get("isPublic")
                ),
                cb.isNull(
                        root.get("deletedAt")
                )
        );
    }

    /**
     * 키워드 검색: 제목 또는 설명(요약)에 포함 (대소문자 무시)
     */
    public static Specification<Project> keywordContains(
            String keyword
    ) {

        return (root, query, cb) -> {

            if (keyword == null || keyword.isBlank()) {
                return cb.conjunction();
            }

            String pattern = "%" + keyword.strip().toLowerCase(Locale.ROOT) + "%";

            return cb.or(
                    cb.like(cb.lower(root.get("title")), pattern),
                    cb.like(cb.lower(root.get("description")), pattern)
            );
        };
    }

    /**
     * 태그 AND 검색: 선택한 태그를 모두 가진 프로젝트만
     * - 태그마다 EXISTS 서브쿼리를 사용해 조인 중복(행 뻥튀기)과 distinct가 필요 없다.
     */
    public static Specification<Project> hasAllTags(
            List<String> tags
    ) {

        return (root, query, cb) -> {

            if (tags == null || tags.isEmpty()) {
                return cb.conjunction();
            }

            Set<String> tagNames = tags.stream()
                    .filter(Objects::nonNull)
                    .map(String::strip)
                    .filter(tag -> !tag.isEmpty())
                    .collect(Collectors.toCollection(LinkedHashSet::new));

            if (tagNames.isEmpty()) {
                return cb.conjunction();
            }

            Predicate[] predicates = tagNames.stream()
                    .map(tagName -> {
                        Subquery<Long> subquery = query.subquery(Long.class);
                        Root<ProjectTag> projectTag = subquery.from(ProjectTag.class);

                        subquery.select(cb.literal(1L))
                                .where(
                                        cb.equal(projectTag.get("project"), root),
                                        cb.equal(projectTag.get("tag").get("tagName"), tagName)
                                );

                        return cb.exists(subquery);
                    })
                    .toArray(Predicate[]::new);

            return cb.and(predicates);
        };
    }
}
