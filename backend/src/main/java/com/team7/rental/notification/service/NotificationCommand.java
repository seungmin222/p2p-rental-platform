package com.team7.rental.notification.service;

import com.team7.rental.notification.entity.NotificationTargetType;
import com.team7.rental.notification.entity.NotificationType;

/** 큐에 넣는 알림 발행 요청 하나. {@link NotificationService#send}의 인자와 같다 */
public record NotificationCommand(Long memberId, NotificationType type, NotificationTargetType targetType,
	Long targetId, String eventId) {

	/** 경고 로그에 남길 식별 정보 */
	String describe() {
		return "memberId=" + memberId + ", type=" + type + ", eventId=" + eventId;
	}
}
