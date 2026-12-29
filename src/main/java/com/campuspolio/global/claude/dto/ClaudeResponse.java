package com.campuspolio.global.claude.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record ClaudeResponse(

        String id,
        String type,
        String role,
        List<ClaudeContent> content,

        // 응답이 끝난 이유. "max_tokens"면 출력 상한에 걸려 중간에 잘린 응답이다.
        @JsonProperty("stop_reason")
        String stopReason

) {
}
