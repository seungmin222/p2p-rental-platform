package com.team7.rental.notification.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.team7.rental.notification.dto.NotificationResponse;
import com.team7.rental.notification.entity.NotificationTargetType;
import com.team7.rental.notification.entity.NotificationType;
import com.team7.rental.notification.service.NotificationBatchTxService.SavedNotification;

class NotificationBatchWriterTest {

	private final NotificationBatchTxService txService = mock(NotificationBatchTxService.class);
	private final NotificationService notificationService = mock(NotificationService.class);
	private NotificationBatchWriter writer;

	@AfterEach
	void tearDown() {
		if (writer != null) {
			writer.stop();
		}
	}

	private static NotificationCommand command(long memberId, String eventId) {
		return new NotificationCommand(memberId, NotificationType.RESERVATION_CONFIRMED,
			NotificationTargetType.RENTAL, 10L, eventId);
	}

	private NotificationBatchWriter newWriter(boolean async, int size, long maxWaitMs, int pool, int queue,
		int await) {
		when(notificationService.isEnabled(anyLong(), any())).thenReturn(true);
		return new NotificationBatchWriter(txService, notificationService, async, size, maxWaitMs, pool, queue, await);
	}

	@Test
	@DisplayName("async=false면 호출 스레드에서 바로 저장하고 새로 저장된 알림을 전달한다")
	void syncSavesAndPushes() {
		writer = newWriter(false, 100, 20, 1, 10, 1);
		NotificationResponse response = new NotificationResponse(1L, NotificationType.RESERVATION_CONFIRMED, "c",
			NotificationTargetType.RENTAL, 10L, false, LocalDateTime.now());
		when(txService.insertBatch(anyList())).thenReturn(List.of(new SavedNotification(1L, response)));

		writer.offer(command(1L, "e1"));

		verify(txService).insertBatch(List.of(command(1L, "e1")));
		verify(notificationService).push(1L, response);
	}

	@Test
	@DisplayName("묶음 저장이 실패하면 그 묶음을 한 건씩 다시 저장하고 한 건이 실패해도 나머지는 저장한다")
	void fallsBackToOneByOne() {
		writer = newWriter(false, 100, 20, 1, 10, 1);
		when(txService.insertBatch(anyList())).thenThrow(new IllegalStateException("boom"));
		doThrow(new IllegalStateException("bad")).when(notificationService)
			.send(eq(1L), any(), any(), anyLong(), eq("e1"));

		writer.process(List.of(command(1L, "e1"), command(2L, "e2")));

		verify(notificationService).send(eq(2L), eq(NotificationType.RESERVATION_CONFIRMED),
			eq(NotificationTargetType.RENTAL), eq(10L), eq("e2"));
	}

	@Test
	@DisplayName("큐에 쌓인 알림은 size건씩 묶어서 저장한다")
	void batchesBySize() {
		writer = newWriter(true, 5, 500, 1, 100, 5);
		List<Integer> sizes = new CopyOnWriteArrayList<>();
		when(txService.insertBatch(anyList())).thenAnswer(inv -> {
			sizes.add(((List<?>)inv.getArgument(0)).size());
			return List.of();
		});
		for (int i = 0; i < 10; i++) {
			writer.offer(command(1L, "e" + i));
		}

		writer.start();
		writer.stop();

		assertThat(sizes).containsExactly(5, 5);
	}

	@Test
	@DisplayName("size에 못 미쳐도 max-wait-ms가 지나면 모인 만큼 저장한다")
	void flushesAfterMaxWait() {
		writer = newWriter(true, 100, 20, 1, 100, 5);
		when(txService.insertBatch(anyList())).thenReturn(List.of());
		writer.start();

		writer.offer(command(1L, "e1"));

		verify(txService, timeout(TimeUnit.SECONDS.toMillis(5))).insertBatch(List.of(command(1L, "e1")));
	}

	@Test
	@DisplayName("큐가 가득 차면 넘친 알림은 버리고 던지지 않는다")
	void dropsWhenQueueFull() {
		writer = newWriter(true, 100, 20, 1, 2, 1);
		List<NotificationCommand> saved = new CopyOnWriteArrayList<>();
		when(txService.insertBatch(anyList())).thenAnswer(inv -> {
			saved.addAll(inv.getArgument(0));
			return List.of();
		});
		// 워커를 시작하기 전이라 큐 2칸이 찬다
		for (int i = 0; i < 5; i++) {
			writer.offer(command(1L, "e" + i));
		}

		writer.start();
		writer.stop();

		assertThat(saved).hasSize(2);
	}

	@Test
	@DisplayName("멈출 때 남은 알림을 마저 저장하고 멈춘 뒤 들어온 것은 버린다")
	void drainsOnStopThenDrops() {
		writer = newWriter(true, 100, 20, 2, 100, 5);
		List<NotificationCommand> saved = new CopyOnWriteArrayList<>();
		when(txService.insertBatch(anyList())).thenAnswer(inv -> {
			saved.addAll(inv.getArgument(0));
			return List.of();
		});
		writer.start();
		for (int i = 0; i < 30; i++) {
			writer.offer(command(1L, "e" + i));
		}

		writer.stop();
		writer.offer(command(1L, "late"));

		assertThat(saved).hasSize(30).noneMatch(c -> c.eventId().equals("late"));
	}
}
