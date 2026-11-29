package com.team7.rental.review.dto;

import com.team7.rental.review.entity.ComplimentType;

import io.swagger.v3.oas.annotations.media.Schema;

/** 받은 칭찬 항목별 횟수 (REQ-054, 사용자 프로필 REQ-021) */
public record ComplimentCountResponse(
	@Schema(description = "칭찬 항목")
	ComplimentType type,

	@Schema(description = "이 항목을 받은 후기 수", example = "3")
	long count) {
}
