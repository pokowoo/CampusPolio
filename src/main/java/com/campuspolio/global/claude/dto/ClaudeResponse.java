package com.campuspolio.global.claude.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record ClaudeResponse(

        String id,
        String type,
        String role,
        List<ClaudeContent> content,

        // 응답이 끝난 이유. end_turn이 정상 종료이고, max_tokens 등은 잘린 응답이다.
        @JsonProperty("stop_reason")
        String stopReason,

        // 사용한 토큰 수. 잘림이 생겼을 때 상한 조정 근거로 로그에 남긴다.
        ClaudeUsage usage

) {
}
