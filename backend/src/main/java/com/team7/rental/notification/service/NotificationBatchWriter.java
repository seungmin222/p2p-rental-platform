package com.team7.rental.notification.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * 알림 저장 AFTER_COMMIT 리스너가 맡긴 알림을 요청 스레드 밖에서 모아서 저장한다.
 * <p>
 * 왜 요청 스레드 밖인가: AFTER_COMMIT 콜백은 커밋 직후·커넥션 반납 전에 같은 스레드에서 돈다. 여기서 알림을 저장하면(REQUIRES_NEW) 요청 하나가
 * 커넥션 2개를 잡아 동시 요청이 풀 크기를 넘을 때 Hikari 풀이 교착된다(docs/experiments/load-test.md "병목"). 워커 스레드는 묶음당 커넥션을
 * 하나만 잡는다.
 * <p>
 * 왜 묶는가: 한 건씩 저장하면 DB가 바쁠 때 한 건에 약 20ms가 걸려 앱당 초당 약 200건에서 막혔다. 워커가 큐에서 최대 {@code size}건 또는
 * 최대 {@code maxWaitMs} 중 먼저 오는 기준으로 꺼내 한 번에 저장한다({@link NotificationBatchTxService}).
 * <ul>
 *   <li>큐가 가득 차거나 종료 중이면 버리고 경고 로그만 남긴다. 호출자 스레드 실행은 위 교착을 다시 만든다.</li>
 *   <li>묶음 저장이 실패하면 그 묶음만 한 건씩({@link NotificationService#send}) 다시 저장해 실패한 한 건이 나머지를 막지 않게 한다.</li>
 *   <li>실시간 전달(STOMP)은 묶음이 커밋된 뒤 새로 저장된 알림마다 전달 전용 스레드가 한다(전송이 막혀도 저장이 밀리지 않게). 전달 큐가 차면 전달만 버린다(DB 저장이 기준). 저장·전달 실패는 던지지 않는다.</li>
 *   <li>종료 때는 웹 서버가 멈춘 뒤 큐가 빌 때까지(마지막 묶음 포함) 정해진 시간까지 기다린다. SmartLifecycle이라 DataSource가 닫히기 전에 멈춘다.</li>
 * </ul>
 * 테스트는 app.notification.batch.async=false로 호출 스레드에서 크기 1짜리 묶음으로 바로 저장해 결과를 결정적으로 검증한다.
 */
@Slf4j
@Component
public class NotificationBatchWriter implements SmartLifecycle {

	/** 웹 서버(graceful shutdown 포함)보다 늦게 멈춰, 마지막 요청이 남긴 알림까지 받는다 */
	private static final int PHASE = SmartLifecycle.DEFAULT_PHASE - 4096;

	private final NotificationBatchTxService batchTxService;
	private final NotificationService notificationService;
	private final boolean async;
	private final int size;
	private final long maxWaitMillis;
	private final int poolSize;
	private final long awaitTerminationMillis;
	private final BlockingQueue<NotificationCommand> queue;
	private final BlockingQueue<NotificationBatchTxService.SavedNotification> pushQueue;
	private final List<Thread> workers = new ArrayList<>();
	private Thread pusher;
	private final AtomicLong droppedPushes = new AtomicLong();
	private volatile boolean accepting;
	private volatile boolean running;

	public NotificationBatchWriter(NotificationBatchTxService batchTxService,
		NotificationService notificationService, @Value("${app.notification.batch.async:true}")
		boolean async, @Value("${app.notification.batch.size:100}")
		int size, @Value("${app.notification.batch.max-wait-ms:20}")
		long maxWaitMillis, @Value("${app.notification.batch.pool-size:4}")
		int poolSize, @Value("${app.notification.batch.queue-capacity:5000}")
		int queueCapacity, @Value("${app.notification.batch.await-termination-seconds:10}")
		int awaitTerminationSeconds) {
		this.batchTxService = batchTxService;
		this.notificationService = notificationService;
		this.async = async;
		this.size = Math.max(1, size);
		this.maxWaitMillis = maxWaitMillis;
		this.poolSize = Math.max(1, poolSize);
		this.awaitTerminationMillis = TimeUnit.SECONDS.toMillis(awaitTerminationSeconds);
		this.queue = new ArrayBlockingQueue<>(Math.max(1, queueCapacity));
		this.pushQueue = new ArrayBlockingQueue<>(Math.max(1, queueCapacity));
		this.accepting = true;
	}

	/** 알림 저장을 맡긴다. 큐가 가득 찼거나 종료 중이면 버리고, 어떤 경우에도 던지지 않는다 */
	public void offer(NotificationCommand command) {
		if (!async) {
			process(List.of(command));
			return;
		}
		if (!accepting || !queue.offer(command)) {
			log.warn("Notification listener task dropped (queue full or shutting down): {}", command.describe());
		}
	}

	private void workerLoop() {
		List<NotificationCommand> batch = new ArrayList<>(size);
		while (true) {
			batch.clear();
			try {
				NotificationCommand first = queue.poll(100, TimeUnit.MILLISECONDS);
				if (first == null) {
					if (!accepting) {
						return;
					}
					continue;
				}
				batch.add(first);
				queue.drainTo(batch, size - 1);
				long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMillis);
				while (batch.size() < size) {
					long remaining = deadline - System.nanoTime();
					if (remaining <= 0) {
						break;
					}
					NotificationCommand next = queue.poll(remaining, TimeUnit.NANOSECONDS);
					if (next == null) {
						break;
					}
					batch.add(next);
					queue.drainTo(batch, size - batch.size());
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				if (!batch.isEmpty()) {
					process(new ArrayList<>(batch));
				}
				return;
			}
			process(new ArrayList<>(batch));
		}
	}

	/** 묶음 하나를 저장하고 전달한다. 던지지 않는다 */
	void process(List<NotificationCommand> batch) {
		List<NotificationCommand> enabled = batch.stream()
			.filter(c -> notificationService.isEnabled(c.memberId(), c.type()))
			.toList();
		if (enabled.isEmpty()) {
			return;
		}
		List<NotificationBatchTxService.SavedNotification> saved;
		try {
			saved = batchTxService.insertBatch(enabled);
		} catch (RuntimeException e) {
			log.warn("Notification batch save failed, retrying one by one: size={}, error={}", enabled.size(),
				e.toString());
			saveOneByOne(enabled);
			return;
		}
		for (NotificationBatchTxService.SavedNotification s : saved) {
			if (!async) {
				notificationService.push(s.memberId(), s.notification());
			} else if (!pushQueue.offer(s) && droppedPushes.incrementAndGet() % 1000 == 1) {
				log.warn("Notification push dropped (push queue full): total={}", droppedPushes.get());
			}
		}
	}

	/** 실시간 전달은 저장 워커와 다른 스레드에서 한다. STOMP 전송이 막혀도 저장이 밀리지 않게 하려는 것이다 */
	private void pushLoop() {
		while (true) {
			try {
				NotificationBatchTxService.SavedNotification next = pushQueue.poll(100, TimeUnit.MILLISECONDS);
				if (next == null) {
					if (!accepting && queue.isEmpty()) {
						return;
					}
					continue;
				}
				notificationService.push(next.memberId(), next.notification());
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

	private void saveOneByOne(List<NotificationCommand> commands) {
		for (NotificationCommand c : commands) {
			try {
				notificationService.send(c.memberId(), c.type(), c.targetType(), c.targetId(), c.eventId());
			} catch (RuntimeException e) {
				log.warn("Notification save failed: {}, error={}", c.describe(), e.toString());
			}
		}
	}

	@Override
	public synchronized void start() {
		if (running) {
			return;
		}
		running = true;
		accepting = true;
		if (async) {
			for (int i = 0; i < poolSize; i++) {
				Thread worker = new Thread(this::workerLoop, "notify-batch-" + i);
				worker.setDaemon(true);
				workers.add(worker);
				worker.start();
			}
			pusher = new Thread(this::pushLoop, "notify-push");
			pusher.setDaemon(true);
			pusher.start();
		}
	}

	@Override
	public synchronized void stop() {
		accepting = false;
		running = false;
		long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(awaitTerminationMillis);
		for (Thread worker : workers) {
			try {
				worker.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		for (Thread worker : workers) {
			if (worker.isAlive()) {
				worker.interrupt();
			}
		}
		workers.clear();
		if (pusher != null) {
			try {
				pusher.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			if (pusher.isAlive()) {
				pusher.interrupt();
			}
			pusher = null;
		}
		List<NotificationCommand> left = new ArrayList<>();
		queue.drainTo(left);
		if (!left.isEmpty()) {
			log.warn("Notification listener task dropped (shutdown timeout): count={}, first={}", left.size(),
				left.get(0).describe());
		}
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	@Override
	public int getPhase() {
		return PHASE;
	}
}
