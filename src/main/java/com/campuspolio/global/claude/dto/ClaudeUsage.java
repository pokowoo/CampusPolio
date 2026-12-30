package com.campuspolio.global.claude.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ClaudeUsage(

        @JsonProperty("input_tokens")
        Integer inputTokens,

        @JsonProperty("output_tokens")
        Integer outputTokens

) {
}
