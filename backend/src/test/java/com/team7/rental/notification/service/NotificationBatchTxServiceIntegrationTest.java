package com.team7.rental.notification.service;

import static org.assertj.core.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.team7.rental.member.entity.Member;
import com.team7.rental.notification.entity.NotificationTargetType;
import com.team7.rental.notification.entity.NotificationType;
import com.team7.rental.notification.repository.NotificationRepository;
import com.team7.rental.notification.service.NotificationBatchTxService.SavedNotification;
import com.team7.rental.support.IntegrationTestSupport;

class NotificationBatchTxServiceIntegrationTest extends IntegrationTestSupport {

	@Autowired
	private NotificationBatchTxService batchTxService;

	@Autowired
	private NotificationBatchWriter writer;

	@Autowired
	private NotificationRepository notificationRepository;

	private static NotificationCommand command(Long memberId, NotificationType type, String eventId) {
		return new NotificationCommand(memberId, type, NotificationTargetType.RENTAL, 10L, eventId);
	}

	@Test
	@DisplayName("여러 건을 한 번에 저장하고 건마다 id를 돌려준다. 묶음 안 중복은 한 건만 저장한다")
	void savesBatchWithIds() {
		Member a = fixture.createVerifiedMember().member();
		Member b = fixture.createVerifiedMember().member();

		List<SavedNotification> saved = batchTxService.insertBatch(
			List.of(command(a.getId(), NotificationType.RESERVATION_CONFIRMED, "RESERVATION_CONFIRMED:10"),
				command(b.getId(), NotificationType.RESERVATION_CONFIRMED, "RESERVATION_CONFIRMED:10"),
				command(a.getId(), NotificationType.RESERVATION_CONFIRMED, "RESERVATION_CONFIRMED:10")));

		assertThat(saved).hasSize(2);
		assertThat(saved).extracting(s -> s.notification().notificationId())
			.doesNotContainNull()
			.doesNotHaveDuplicates();
		assertThat(notificationRepository.count()).isEqualTo(2);
		SavedNotification first = saved.get(0);
		assertThat(notificationRepository.findById(first.notification().notificationId())).hasValueSatisfying(n -> {
			assertThat(n.getMemberId()).isEqualTo(first.memberId());
			assertThat(n.getContent()).isEqualTo(first.notification().content());
			assertThat(n.isRead()).isFalse();
		});
	}

	@Test
	@DisplayName("이미 저장된 (회원, event_id)는 다시 저장하지 않는다")
	void skipsExisting() {
		Member a = fixture.createVerifiedMember().member();
		var cmd = command(a.getId(), NotificationType.OVERDUE, "OVERDUE:10");
		batchTxService.insertBatch(List.of(cmd));

		List<SavedNotification> again = batchTxService
			.insertBatch(List.of(cmd, command(a.getId(), NotificationType.OVERDUE, "OVERDUE:11")));

		assertThat(again).hasSize(1);
		assertThat(notificationRepository.count()).isEqualTo(2);
	}

	@Test
	@DisplayName("묶음 안 한 건이 실패(없는 회원 FK)해도 나머지는 한 건씩 다시 저장돼 살아난다")
	void failedRowDoesNotBlockOthers() {
		Member a = fixture.createVerifiedMember().member();
		long missingMember = 987654321L;

		writer.process(List.of(command(missingMember, NotificationType.OVERDUE, "OVERDUE:10"),
			command(a.getId(), NotificationType.OVERDUE, "OVERDUE:10")));

		assertThat(notificationRepository.count()).isEqualTo(1);
		assertThat(notificationRepository.existsByMemberIdAndEventId(a.getId(), "OVERDUE:10")).isTrue();
	}
}
