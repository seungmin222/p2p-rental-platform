package com.team7.rental.review.service;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team7.rental.review.dto.ComplimentCountResponse;
import com.team7.rental.review.entity.ComplimentType;
import com.team7.rental.review.repository.ReviewRepository;

import lombok.RequiredArgsConstructor;

/**
 * 받은 칭찬 항목별 횟수 (REQ-054). 사용자 프로필(member 도메인)이 부른다. 회원 쪽에 의존하지 않아 프로필 조회와 빈 순환이 없다.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ComplimentCountReader {

	private final ReviewRepository reviewRepository;

	/** @return 모든 칭찬 항목을 enum 순서로, 받은 적 없는 항목은 0. 쿼리 1개 */
	public List<ComplimentCountResponse> countReceived(Long memberId) {
		Map<ComplimentType, Long> counts = new EnumMap<>(ComplimentType.class);
		for (Object[] row : reviewRepository.countComplimentsByTarget(memberId)) {
			counts.put((ComplimentType)row[0], (Long)row[1]);
		}
		return Arrays.stream(ComplimentType.values())
			.map(type -> new ComplimentCountResponse(type, counts.getOrDefault(type, 0L)))
			.toList();
	}
}
