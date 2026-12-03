/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.netty.util.Timer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import io.tarantool.core.IProtoClient;
import io.tarantool.core.connection.ConnectionCloseEvent;
import io.tarantool.core.protocol.IProtoResponse;
import io.tarantool.pool.IProtoClientPoolImpl.ConnectionStatistics;
import io.tarantool.pool.PoolEntry.PoolEntryMetrics;
import io.tarantool.pool.availability.AvailabilityPolicy;
import io.tarantool.pool.availability.Metadata;
import io.tarantool.pool.availability.heartbeat.DefaultNoopAvailabilityPolicy;
import io.tarantool.pool.exceptions.PoolClosedException;
import io.tarantool.pool.support.FakeTimer;
import io.tarantool.pool.support.FakeTimer.FakeTimeout;
import io.tarantool.pool.support.FlakyTimer;
import io.tarantool.pool.support.RecordingPoolEntryView;
import io.tarantool.pool.support.RecordingPoolEntryView.RecordingPoolEventListener;
import io.tarantool.pool.support.ScriptedPolicy;
import io.tarantool.pool.support.StubClient;

/**
 * Unit tests of the reconnection of {@link PoolEntry}.
 *
 * <p>The entry works with a scripted client and a manual timer, so the tests do not need a network:
 * a connect that fails, the moment when the reconnect timer fires and the moment of the close are
 * chosen by the test.
 */
@TestInstance(Lifecycle.PER_METHOD)
@Execution(ExecutionMode.CONCURRENT)
@Timeout(value = 20, unit = TimeUnit.SECONDS)
public class PoolEntryTest {

  private static final String TAG = "node-a";
  private static final int IDX = 0;
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
  private static final Duration RECONNECT_AFTER_TIMEOUT = Duration.ofMillis(500);
  private static final Duration NEXT_CONNECT_TIMEOUT = Duration.ofMillis(2_500);
  private static final Duration WAIT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration BLOCKED_CHECK_TIMEOUT = Duration.ofMillis(300);
  private static final PoolEntryState UNLOCKED = ScriptedPolicy.INITIAL_STATE;
  private static final PoolEntryState LOCKED = new PoolEntryState("TEST_LOCKED", true) {};

  private FakeTimer timer;
  private StubClient client;
  private ScriptedPolicy policy;
  private RecordingPoolEventListener listener;
  private ConnectionStatistics statistics;

  @BeforeEach
  void setUp() {
    this.timer = new FakeTimer();
    this.client = StubClient.create();
    this.policy = new ScriptedPolicy();
    this.listener = new RecordingPoolEventListener();
    this.statistics = new ConnectionStatistics();
  }

  /**
   * Checks that a failed session schedules the reconnect and tells the listener about it.
   *
   * <p>The reconnect must be scheduled with the {@code reconnectAfter} delay, the listener must get
   * the failure and the scheduled reconnect, and the statistics must count the entry as unavailable
   * and reconnecting.
   */
  @Test
  void testFailedSessionSchedulesReconnect() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(this.timer)) {

      final CompletableFuture<IProtoClient> cf = entry.connect();

      Assertions.assertTrue(cf.isCompletedExceptionally(), "The connect future must fail");
      Assertions.assertEquals(1, this.timer.pendingCount(), "The reconnect must be scheduled");
      Assertions.assertEquals(
          RECONNECT_AFTER_TIMEOUT, Duration.ofMillis(this.timer.lastScheduled().delayMillis()));
      Assertions.assertEquals(
          Arrays.asList("onConnectionClosed", "onConnectionFailed", "onReconnectScheduled"),
          this.listener.events());
      Assertions.assertEquals(1, this.statistics.unavailable());
      Assertions.assertEquals(1, this.statistics.reconnecting());
      Assertions.assertTrue(entry.isLocked(), "The entry must be hidden from the load balancer");
    }
  }

  /** Checks that the fired reconnect timer starts a new session. */
  @Test
  void testReconnectTimerStartsNewSession() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();

      this.timer.fireNext();

      Assertions.assertEquals(
          2, this.client.connectCalls(), "A new session must connect the client");
    }
  }

  /**
   * Checks that a series of failed sessions does not leak timers or counters.
   *
   * <p>Every failure schedules exactly one reconnect, which is the only pending timer. The entry is
   * counted as reconnecting once, not once per failure.
   */
  @Test
  void testReconnectIsInfiniteAndDoesNotLeak() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(this.timer)) {
      final int failures = 20;
      entry.connect();

      for (int i = 1; i < failures; i++) {
        Assertions.assertEquals(1, this.timer.pendingCount(), "Failure " + i);
        this.timer.fireNext();
      }

      Assertions.assertEquals(failures, this.client.connectCalls());
      Assertions.assertEquals(1, this.timer.pendingCount());
      Assertions.assertEquals(failures, this.timer.scheduledCount(), "One timer per failure");
      Assertions.assertEquals(0, this.timer.cancelledCount());
      Assertions.assertEquals(failures, this.listener.connectionFailedCount());
      Assertions.assertEquals(failures, this.listener.connectionClosedCount());
      Assertions.assertEquals(failures, this.listener.reconnectScheduledCount());
      Assertions.assertEquals(1, this.statistics.reconnecting());
      Assertions.assertEquals(1, this.statistics.unavailable());
    }
  }

  /** Checks that the close cancels the reconnect timer and settles the statistics. */
  @Test
  void testCloseWhileWaitingForReconnectCancelsTimer() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      final FakeTimeout reconnect = this.timer.lastScheduled();

      entry.close();

      Assertions.assertTrue(reconnect.isCancelled(), "The reconnect timer must be cancelled");
      Assertions.assertEquals(0, this.timer.pendingCount());
      Assertions.assertEquals(0, this.statistics.reconnecting());
      Assertions.assertEquals(0, this.statistics.unavailable());
      Assertions.assertEquals(1, this.client.connectCalls(), "No new session must be created");
    }
  }

  /** Checks that a reconnect timer that fires after the close does not start a session. */
  @Test
  void testReconnectFiredAfterCloseDoesNotStartSession() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      final FakeTimeout reconnect = this.timer.lastScheduled();
      entry.close();

      reconnect.fire();

      Assertions.assertEquals(
          1, this.client.connectCalls(), "No session must start after the close");
      Assertions.assertEquals(0, this.timer.pendingCount());
      Assertions.assertEquals(0, this.statistics.reconnecting());
    }
  }

  /**
   * Checks the close of the session that the fired reconnect timer has just started.
   *
   * <p>The timer fires first and the new session is waiting for the connect, then the entry is
   * closed. The session must be closed without scheduling one more reconnect.
   */
  @Test
  void testCloseRightAfterReconnectFiredClosesNewSession() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      this.client.connectReturns(new CompletableFuture<>());
      this.timer.fireNext();
      Assertions.assertEquals(2, this.client.connectCalls());

      entry.close();

      Assertions.assertEquals(2, this.client.closeCalls(), "The new session must close the client");
      Assertions.assertEquals(0, this.timer.pendingCount(), "No reconnect must be scheduled");
      Assertions.assertEquals(0, this.statistics.reconnecting());
      Assertions.assertEquals(0, this.statistics.unavailable());
    }
  }

  /**
   * Checks the race between the reconnect timer and the close, many times in a row.
   *
   * <p>Whatever happens first, there must be at most one more session, no timer must be left and
   * the statistics must be settled.
   */
  @Test
  void testReconnectRacingWithCloseLeavesNothingBehind() throws Exception {
    final ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (int i = 0; i < 200; i++) {
        setUp();
        this.client.connectFails(new TimeoutException("connect"));
        try (PoolEntry entry = newEntry(this.timer)) {
          entry.connect();
          final FakeTimeout reconnect = this.timer.lastScheduled();
          final CountDownLatch start = new CountDownLatch(1);

          final CompletableFuture<Void> fire =
              CompletableFuture.runAsync(() -> run(start, reconnect::fire), pool);
          final CompletableFuture<Void> close =
              CompletableFuture.runAsync(() -> run(start, entry::close), pool);
          start.countDown();
          CompletableFuture.allOf(fire, close).get(WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);

          final String iteration = "Iteration " + i;
          Assertions.assertTrue(this.client.connectCalls() <= 2, iteration);
          Assertions.assertEquals(0, this.timer.pendingCount(), iteration);
          Assertions.assertEquals(0, this.statistics.reconnecting(), iteration);
          Assertions.assertEquals(0, this.statistics.unavailable(), iteration);
        }
      }
    } finally {
      pool.shutdownNow();
    }
  }

  /**
   * Checks that a timer that cannot schedule the reconnect does not break the entry.
   *
   * <p>The exception must not leave the entry, and the {@code reconnecting} statistics must be
   * consistent with the timer: the entry must not be counted as reconnecting if nothing is going to
   * reconnect it. The close must leave the statistics settled.
   */
  @Test
  void testTimerFailureWhileSchedulingReconnectKeepsStatisticsConsistent() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(new FlakyTimer(this.timer, 1))) {

      final CompletableFuture<IProtoClient> cf = Assertions.assertDoesNotThrow(entry::connect);

      Assertions.assertTrue(cf.isCompletedExceptionally());
      final int scheduled = this.timer.pendingCount();
      Assertions.assertEquals(
          scheduled,
          this.statistics.reconnecting(),
          "The entry must be counted as reconnecting only if a reconnect is scheduled");

      Assertions.assertDoesNotThrow(entry::close);

      Assertions.assertEquals(0, this.statistics.reconnecting());
      Assertions.assertEquals(0, this.statistics.unavailable());
    }
  }

  /**
   * Checks that a new connect timeout is applied to the next session only.
   *
   * <p>The first session is waiting for to connect when the timeout is changed: it must keep the
   * old timeout. The session started by the reconnect must use the new one.
   */
  @Test
  void testConnectTimeoutIsAppliedToNextSession() {
    final CompletableFuture<Void> firstConnect = new CompletableFuture<>();
    this.client.connectReturns(firstConnect);
    try (PoolEntry entry = newEntry(this.timer)) {
      final InetSocketAddress address = metadata().settings().getAddress();
      entry.connect();

      entry.setConnectTimeout(NEXT_CONNECT_TIMEOUT.toMillis());

      Mockito.verify(this.client.client()).connect(address, CONNECT_TIMEOUT.toMillis(), true);
      Mockito.verify(this.client.client(), Mockito.never())
          .connect(address, NEXT_CONNECT_TIMEOUT.toMillis(), true);

      firstConnect.completeExceptionally(new TimeoutException("connect"));
      this.timer.fireNext();

      Mockito.verify(this.client.client()).connect(address, NEXT_CONNECT_TIMEOUT.toMillis(), true);
    }
  }

  /**
   * Checks that a repeated connect returns the future of the running session.
   *
   * <p>The second call must not start a new session: the client is connected once, and the future
   * stays the same after to connect has completed.
   */
  @Test
  void testRepeatedConnectReturnsSameFuture() {
    final CompletableFuture<Void> connect = new CompletableFuture<>();
    this.client.connectReturns(connect);
    try (PoolEntry entry = newEntry(this.timer)) {
      final CompletableFuture<IProtoClient> first = entry.connect();

      Assertions.assertSame(first, entry.connect());
      Assertions.assertEquals(1, this.client.connectCalls());

      connect.complete(null);

      Assertions.assertTrue(first.isDone());
      Assertions.assertFalse(first.isCompletedExceptionally());
      Assertions.assertSame(first, entry.connect());
      Assertions.assertEquals(1, this.client.connectCalls());
    }
  }

  /**
   * Checks that a connect while the entry waits for the reconnect does not start a new attempt.
   *
   * <p>The future of the failed session is returned: the reconnect is the business of the timer.
   */
  @Test
  void testConnectWhileWaitingForReconnectReturnsFailedFuture() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(this.timer)) {
      final CompletableFuture<IProtoClient> failed = entry.connect();
      Assertions.assertTrue(failed.isCompletedExceptionally());

      final CompletableFuture<IProtoClient> again = entry.connect();

      Assertions.assertSame(failed, again);
      Assertions.assertEquals(1, this.client.connectCalls(), "No new attempt must be started");
      Assertions.assertEquals(1, this.timer.pendingCount(), "The reconnect must stay scheduled");
    }
  }

  /** Checks that a connect of an entry that has never been connected fails after the close. */
  @Test
  void testConnectAfterCloseFailsWithPoolClosedException() {
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.close();

      final CompletableFuture<IProtoClient> cf = entry.connect();

      assertPoolClosed(cf);
      Assertions.assertEquals(0, this.client.connectCalls(), "The client must not be connected");
    }
  }

  /** Checks that a connect after the close of a connected entry fails and does not reconnect. */
  @Test
  void testConnectAfterCloseOfConnectedEntryFailsWithPoolClosedException() {
    try (PoolEntry entry = newEntry(this.timer)) {
      Assertions.assertFalse(entry.connect().isCompletedExceptionally());
      entry.close();

      final CompletableFuture<IProtoClient> cf = entry.connect();

      assertPoolClosed(cf);
      Assertions.assertEquals(1, this.client.connectCalls(), "No new session must be started");
    }
  }

  /**
   * Checks that connects from many threads at once start exactly one session.
   *
   * <p>All the callers must get the same future, and the client must be connected once.
   */
  @Test
  void testConcurrentConnectsStartOneSession() throws Exception {
    final CompletableFuture<Void> connect = new CompletableFuture<>();
    this.client.connectReturns(connect);
    final int threads = 16;
    final ExecutorService pool = Executors.newFixedThreadPool(threads);
    try (PoolEntry entry = newEntry(this.timer)) {
      final CountDownLatch start = new CountDownLatch(1);
      final List<CompletableFuture<CompletableFuture<IProtoClient>>> calls = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        calls.add(
            CompletableFuture.supplyAsync(
                () -> {
                  run(start, () -> {});
                  return entry.connect();
                },
                pool));
      }
      start.countDown();

      final CompletableFuture<IProtoClient> first =
          calls.get(0).get(WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
      for (final CompletableFuture<CompletableFuture<IProtoClient>> call : calls) {
        Assertions.assertSame(first, call.get(WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS));
      }
      Assertions.assertEquals(1, this.client.connectCalls(), "Exactly one session must connect");

      connect.complete(null);

      Assertions.assertTrue(first.isDone());
      Assertions.assertFalse(first.isCompletedExceptionally());
    } finally {
      pool.shutdownNow();
    }
  }

  /**
   * Checks that the calls made through the view of a finished session are ignored.
   *
   * <p>A stale task of the policy must not change the state of the entry, recycle the new session
   * or notify the listener on behalf of it. The view of the current session keeps working.
   */
  @Test
  void testStaleViewCallsAreIgnored() {
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      final PoolEntryView stale = this.policy.startViews().get(0);
      stale.reconnect();
      this.timer.fireNext();
      Assertions.assertEquals(2, this.policy.startCalls(), "The second session must be running");
      final PoolEntryView current = this.policy.startViews().get(1);
      Assertions.assertNotSame(stale, current, "Every session must have its own view");
      current.changeState(UNLOCKED);
      final int closeCalls = this.client.closeCalls();
      final int opened = this.listener.connectionOpenedCount();

      stale.changeState(LOCKED);
      stale.reconnect();
      stale.emit(listener -> listener.onConnectionOpened(TAG, IDX));

      Assertions.assertFalse(entry.isLocked(), "A stale view must not change the state");
      Assertions.assertEquals(0, this.statistics.unavailable());
      Assertions.assertEquals(closeCalls, this.client.closeCalls(), "The session must stay alive");
      Assertions.assertEquals(1, this.policy.stopCalls(), "Only the first session is stopped");
      Assertions.assertEquals(opened, this.listener.connectionOpenedCount());

      current.changeState(LOCKED);

      Assertions.assertTrue(entry.isLocked(), "The current view must keep working");
    }
  }

  /**
   * Checks that a view that is not bound to a session yet can be used.
   *
   * <p>The view passed to {@code initState} is bound to the first session only when the entry
   * connects, but the policy may keep it and use it before.
   */
  @Test
  void testViewCallsBeforeBindingAreAccepted() {
    try (PoolEntry entry = newEntry(this.timer)) {
      final PoolEntryView initial = this.policy.initViews().get(0);

      Assertions.assertDoesNotThrow(() -> initial.changeState(LOCKED));
      Assertions.assertTrue(entry.isLocked());
      Assertions.assertEquals(1, this.statistics.unavailable());
      Assertions.assertDoesNotThrow(() -> initial.emit(l -> l.onConnectionOpened(TAG, IDX)));
      Assertions.assertEquals(1, this.listener.connectionOpenedCount());
      Assertions.assertDoesNotThrow(initial::reconnect);
      Assertions.assertEquals(0, this.client.connectCalls(), "There is no session to recycle");
    }
  }

  /** Checks that the policy cannot change the entry from {@code initState}: it has no state yet. */
  @Test
  void testViewMutationsInInitStateAreForbidden() {
    final List<Consumer<PoolEntryView>> mutations =
        Arrays.asList(
            view -> view.changeState(LOCKED),
            PoolEntryView::reconnect,
            view -> view.emit(listener -> listener.onConnectionOpened(TAG, IDX)));

    for (final Consumer<PoolEntryView> mutation : mutations) {
      this.policy.initStateAction(mutation);

      Assertions.assertThrows(IllegalStateException.class, () -> newEntry(this.timer));
    }
    Assertions.assertEquals(0, this.statistics.unavailable());
    Assertions.assertEquals(0, this.listener.connectionOpenedCount());
  }

  /**
   * Checks that {@code initState} is called once for the whole life of the entry.
   *
   * <p>Its view is the view of the first session, and every next session gets its own one.
   */
  @Test
  void testInitStateIsCalledOnceAndItsViewBelongsToFirstSession() {
    try (PoolEntry entry = newEntry(this.timer)) {
      Assertions.assertEquals(1, this.policy.initViews().size());
      entry.connect();
      this.policy.startViews().get(0).reconnect();
      this.timer.fireNext();
      this.policy.startViews().get(1).reconnect();
      this.timer.fireNext();

      Assertions.assertEquals(3, this.policy.startCalls());
      Assertions.assertEquals(1, this.policy.initViews().size(), "initState must be called once");
      Assertions.assertSame(this.policy.initViews().get(0), this.policy.startViews().get(0));
      Assertions.assertNotSame(this.policy.initViews().get(0), this.policy.startViews().get(1));
      Assertions.assertNotSame(this.policy.startViews().get(1), this.policy.startViews().get(2));
    }
  }

  /** Checks that a policy that returns no initial state is rejected with a clear message. */
  @Test
  void testNullInitialStateIsRejected() {
    this.policy.initialState(null);

    final NullPointerException e =
        Assertions.assertThrows(NullPointerException.class, () -> newEntry(this.timer));

    Assertions.assertTrue(e.getMessage().contains("initial state"), e.getMessage());
    Assertions.assertEquals(0, this.statistics.unavailable());
  }

  /*
   **********************************************************
   * The statistics
   **********************************************************
   */

  /**
   * Checks the statistics through a failed connect and the successful reconnect after it.
   *
   * <p>The failure counts the entry as unavailable and reconnecting. The successful connect stops
   * the reconnecting, but the entry stays unavailable until the policy makes it available.
   */
  @Test
  void testStatisticsOnFirstFailureAndSuccessAfterIt() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      assertStatistics(1, 1);

      this.client.connectReturns(CompletableFuture.completedFuture(null));
      this.timer.fireNext();
      assertStatistics(1, 0);

      this.policy.startViews().get(0).changeState(UNLOCKED);
      assertStatistics(0, 0);
    }
  }

  /** Checks that the statistics follow the states set by the policy and ignore repeated ones. */
  @Test
  void testStatisticsFollowPolicyStateChanges() {
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      final PoolEntryView view = this.policy.startViews().get(0);
      assertStatistics(0, 0);

      view.changeState(LOCKED);
      assertStatistics(1, 0);

      view.changeState(LOCKED);
      assertStatistics(1, 0);

      view.changeState(UNLOCKED);
      assertStatistics(0, 0);
    }
  }

  /** Checks that the close of a locked entry takes it out of the statistics. */
  @Test
  void testCloseOfLockedEntrySettlesStatistics() {
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      this.policy.startViews().get(0).changeState(LOCKED);
      assertStatistics(1, 0);

      entry.close();

      assertStatistics(0, 0);
    }
  }

  /** Checks that a state set after the close does not touch the statistics. */
  @Test
  void testChangeStateAfterCloseDoesNotTouchStatistics() {
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      final PoolEntryView view = this.policy.startViews().get(0);
      entry.close();

      view.changeState(LOCKED);
      assertStatistics(0, 0);

      view.changeState(UNLOCKED);
      assertStatistics(0, 0);
    }
  }

  /** Checks that a repeated close does not take the entry out of the statistics twice. */
  @Test
  void testDoubleCloseDoesNotDecrementStatisticsTwice() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      assertStatistics(1, 1);

      entry.close();
      assertStatistics(0, 0);

      entry.close();
      assertStatistics(0, 0);
    }
  }

  /*
   **********************************************************
   * The availability state
   **********************************************************
   */

  /** Checks that the noop policy makes the entry available again after a reconnect. */
  @Test
  void testNoopPolicyMakesEntryAvailableAfterReconnect() {
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(new DefaultNoopAvailabilityPolicy())) {
      entry.connect();
      Assertions.assertTrue(entry.isLocked(), "A failed connect must hide the entry");

      this.client.connectReturns(CompletableFuture.completedFuture(null));
      this.timer.fireNext();

      Assertions.assertFalse(entry.isLocked(), "The reconnected entry must be available");
      assertStatistics(0, 0);
    }
  }

  /** Checks that {@code isLocked} follows the state on every stage of the life of the entry. */
  @Test
  void testIsLockedFollowsTheState() {
    try (PoolEntry entry = newEntry(this.timer)) {
      Assertions.assertFalse(entry.isLocked(), "Before the first connect");

      entry.connect();
      final PoolEntryView first = this.policy.startViews().get(0);
      Assertions.assertFalse(entry.isLocked(), "Connected, the policy has not changed anything");

      first.changeState(LOCKED);
      Assertions.assertTrue(entry.isLocked(), "The policy has invalidated the entry");

      first.changeState(UNLOCKED);
      Assertions.assertFalse(entry.isLocked(), "The policy has activated the entry");

      first.reconnect();
      Assertions.assertTrue(entry.isLocked(), "Waiting for the reconnect");

      this.timer.fireNext();
      Assertions.assertTrue(entry.isLocked(), "Reconnected, the policy has not activated it yet");

      this.policy.startViews().get(1).changeState(UNLOCKED);
      Assertions.assertFalse(entry.isLocked(), "Reconnected and activated by the policy");

      entry.close();
      Assertions.assertTrue(entry.isLocked(), "A closed entry must not be handed out");
    }
  }

  /** Checks that an entry whose policy starts it locked is hidden and counted from the start. */
  @Test
  void testLockedInitialStateHidesEntryBeforeConnect() {
    this.policy.initialState(LOCKED);
    try (PoolEntry entry = newEntry(this.timer)) {
      Assertions.assertTrue(entry.isLocked());
      assertStatistics(1, 0);
    }
  }

  /*
   **********************************************************
   * The listener and the metrics
   **********************************************************
   */

  /** Checks the events of a connected entry that loses the connection with a reason. */
  @Test
  void testRemoteCloseReportsFailureAndSchedulesReconnect() {
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      @SuppressWarnings("unchecked")
      final ArgumentCaptor<BiConsumer<IProtoClient, Throwable>> remoteClose =
          ArgumentCaptor.forClass(BiConsumer.class);
      Mockito.verify(this.client.client())
          .onClose(Mockito.eq(ConnectionCloseEvent.CLOSE_BY_REMOTE), remoteClose.capture());

      remoteClose.getValue().accept(this.client.client(), new TimeoutException("reset"));

      Assertions.assertEquals(
          Arrays.asList(
              "onConnectionOpened",
              "onConnectionClosed",
              "onConnectionFailed",
              "onReconnectScheduled"),
          this.listener.events());
      Assertions.assertEquals(1, this.timer.pendingCount());
    }
  }

  /** Checks that a reconnect requested by the policy has no failure: there is no cause. */
  @Test
  void testReconnectRequestedByPolicyReportsNoFailure() {
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();

      this.policy.startViews().get(0).reconnect();

      Assertions.assertEquals(
          Arrays.asList("onConnectionOpened", "onConnectionClosed", "onReconnectScheduled"),
          this.listener.events());
    }
  }

  /** Checks that a listener that fails on every event does not break sessions or reconnects. */
  @Test
  void testFailingListenerDoesNotBreakReconnect() {
    final PoolEventListener failing =
        Mockito.mock(
            PoolEventListener.class,
            invocation -> {
              throw new IllegalStateException("listener failed");
            });
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(failing)) {
      Assertions.assertDoesNotThrow(entry::connect);
      Assertions.assertEquals(1, this.timer.pendingCount(), "The reconnect must be scheduled");

      this.client.connectReturns(CompletableFuture.completedFuture(null));
      this.timer.fireNext();

      Assertions.assertEquals(2, this.client.connectCalls());
      Assertions.assertEquals(1, this.policy.startCalls(), "The second session must be running");
      assertStatistics(1, 0);
    }
  }

  /** Checks the connect metrics of a successful connect, including the measurement of its time. */
  @Test
  void testConnectMetricsOnSuccess() {
    final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    final CompletableFuture<Void> connect = new CompletableFuture<>();
    this.client.connectReturns(connect);
    try (PoolEntry entry = newEntry(new PoolEntryMetrics(registry))) {
      entry.connect();
      Assertions.assertEquals(1, activeConnectMeasurements(registry), "The connect is measured");

      connect.complete(null);

      Assertions.assertEquals(0, activeConnectMeasurements(registry), "The measurement is over");
      Assertions.assertEquals(
          1.0, connectCount(registry, PoolEntryMetrics.POOL_CONNECT_SUCCESS_METRIC));
      Assertions.assertEquals(
          0.0, connectCount(registry, PoolEntryMetrics.POOL_CONNECT_ERRORS_METRIC));
    }
  }

  /** Checks the connect metrics of a failed connect, including the measurement of its time. */
  @Test
  void testConnectMetricsOnFailure() {
    final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    this.client.connectFails(new TimeoutException("connect"));
    try (PoolEntry entry = newEntry(new PoolEntryMetrics(registry))) {
      entry.connect();

      Assertions.assertEquals(0, activeConnectMeasurements(registry), "The measurement is over");
      Assertions.assertEquals(
          0.0, connectCount(registry, PoolEntryMetrics.POOL_CONNECT_SUCCESS_METRIC));
      Assertions.assertEquals(
          1.0, connectCount(registry, PoolEntryMetrics.POOL_CONNECT_ERRORS_METRIC));
    }
  }

  /** Checks that the handler of the ignored packets gets the tag and the index of the entry. */
  @Test
  void testIgnoredPacketsHandlerGetsTagAndIndex() {
    final List<String> received = new CopyOnWriteArrayList<>();
    final List<IProtoResponse> packets = new CopyOnWriteArrayList<>();
    final TripleConsumer<String, Integer, IProtoResponse> handler =
        (tag, index, packet) -> {
          received.add(tag + '/' + index);
          packets.add(packet);
        };
    try (PoolEntry ignored1 = newEntry(handler)) {
      @SuppressWarnings("unchecked")
      final ArgumentCaptor<Consumer<IProtoResponse>> ignored =
          ArgumentCaptor.forClass(Consumer.class);
      Mockito.verify(this.client.client()).onIgnoredPacket(ignored.capture());
      final IProtoResponse packet = StubClient.emptyBodyResponse();

      ignored.getValue().accept(packet);

      Assertions.assertEquals(Collections.singletonList(TAG + '/' + IDX), received);
      Assertions.assertSame(packet, packets.get(0));
    }
  }

  /*
   **********************************************************
   * The close
   **********************************************************
   */

  /**
   * Checks that the close waits for the policy to stop and does not throw.
   *
   * <p>The stop of the policy hangs: the close must still be blocked after a while and must finish
   * once the stop completes.
   */
  @Test
  void testCloseWaitsForPolicyStop() {
    final CompletableFuture<Void> stop = new CompletableFuture<>();
    this.policy.nextStopReturns(stop);
    final ExecutorService pool = Executors.newSingleThreadExecutor();
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();
      final CompletableFuture<Void> closing = CompletableFuture.runAsync(entry::close, pool);

      Assertions.assertThrows(
          TimeoutException.class,
          () -> closing.get(BLOCKED_CHECK_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS),
          "The close must wait for the stop of the policy");

      stop.complete(null);

      Assertions.assertDoesNotThrow(
          () -> closing.get(WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS));
      Assertions.assertEquals(1, this.client.closeCalls());
    } finally {
      pool.shutdownNow();
    }
  }

  /**
   * Checks that {@code closeAsync} is idempotent.
   *
   * <p>The first call returns the future of the finish of the session. A repeated call returns a
   * completed future even if the session is still finishing, and nothing is stopped twice.
   */
  @Test
  void testCloseAsyncIsIdempotent() {
    final CompletableFuture<Void> stop = new CompletableFuture<>();
    this.policy.nextStopReturns(stop);
    try (PoolEntry entry = newEntry(this.timer)) {
      entry.connect();

      final CompletableFuture<Void> first = entry.closeAsync();
      final CompletableFuture<Void> second = entry.closeAsync();

      Assertions.assertFalse(first.isDone(), "The session waits for the stop of the policy");
      Assertions.assertTrue(second.isDone(), "A repeated call must not wait");
      Assertions.assertFalse(second.isCompletedExceptionally());

      stop.complete(null);

      Assertions.assertTrue(first.isDone());
      Assertions.assertFalse(first.isCompletedExceptionally());
      Assertions.assertTrue(entry.closeAsync().isDone());
      Assertions.assertEquals(1, this.policy.stopCalls(), "The policy must be stopped once");
      Assertions.assertEquals(1, this.client.closeCalls(), "The client must be closed once");
    }
  }

  private void assertStatistics(int unavailable, int reconnecting) {
    Assertions.assertEquals(unavailable, this.statistics.unavailable(), "unavailable");
    Assertions.assertEquals(reconnecting, this.statistics.reconnecting(), "reconnecting");
  }

  private static int activeConnectMeasurements(SimpleMeterRegistry registry) {
    return registry.get(PoolEntryMetrics.POOL_CONNECT_TIME_METRIC).longTaskTimer().activeTasks();
  }

  private static double connectCount(SimpleMeterRegistry registry, String name) {
    return registry.get(name).counter().count();
  }

  private static void assertPoolClosed(CompletableFuture<IProtoClient> cf) {
    Assertions.assertTrue(cf.isCompletedExceptionally(), "The connect future must fail");
    final ExecutionException e = Assertions.assertThrows(ExecutionException.class, cf::get);
    Assertions.assertInstanceOf(PoolClosedException.class, e.getCause());
  }

  private PoolEntry newEntry(Timer entryTimer) {
    return newEntry(entryTimer, this.policy, this.listener, null, null);
  }

  private PoolEntry newEntry(AvailabilityPolicy entryPolicy) {
    return newEntry(this.timer, entryPolicy, this.listener, null, null);
  }

  private PoolEntry newEntry(PoolEventListener entryListener) {
    return newEntry(this.timer, this.policy, entryListener, null, null);
  }

  private PoolEntry newEntry(PoolEntryMetrics entryMetrics) {
    return newEntry(this.timer, this.policy, this.listener, entryMetrics, null);
  }

  private PoolEntry newEntry(TripleConsumer<String, Integer, IProtoResponse> packetsHandler) {
    return newEntry(this.timer, this.policy, this.listener, null, packetsHandler);
  }

  private PoolEntry newEntry(
      Timer entryTimer,
      AvailabilityPolicy entryPolicy,
      PoolEventListener entryListener,
      PoolEntryMetrics entryMetrics,
      TripleConsumer<String, Integer, IProtoResponse> ignoredPacketsHandler) {
    return new PoolEntry(
        this.client.client(),
        entryTimer,
        metadata(),
        true,
        CONNECT_TIMEOUT.toMillis(),
        RECONNECT_AFTER_TIMEOUT.toMillis(),
        entryPolicy,
        this.statistics,
        null,
        ignoredPacketsHandler,
        null,
        entryListener,
        entryMetrics);
  }

  private Metadata metadata() {
    return RecordingPoolEntryView.create(TAG, IDX, this.policy, this.client.client()).metadata();
  }

  private static void run(CountDownLatch start, Runnable action) {
    try {
      start.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
    action.run();
  }
}
