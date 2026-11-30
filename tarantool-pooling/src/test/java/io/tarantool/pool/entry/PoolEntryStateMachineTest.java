/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import io.micrometer.core.instrument.LongTaskTimer;
import io.netty.util.Timer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.mockito.Mockito;

import io.tarantool.core.IProtoClient;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.entry.EntryEvent.ClientCloseEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.Outcome;
import io.tarantool.pool.exceptions.PoolClosedException;
import io.tarantool.pool.support.FakeTimer;
import io.tarantool.pool.support.FakeTimer.FakeTimeout;
import io.tarantool.pool.support.FlakyTimer;
import io.tarantool.pool.support.RecordingPoolEntryView;
import io.tarantool.pool.support.ScriptedPolicy;
import io.tarantool.pool.support.StubClient;

@TestInstance(Lifecycle.PER_METHOD)
@Execution(ExecutionMode.CONCURRENT)
@Timeout(value = 10, unit = TimeUnit.SECONDS)
public class PoolEntryStateMachineTest {

  private static final String TAG = "node-a";
  private static final int IDX = 0;
  private static final String CONNECTION_LOST_STATE = "CONNECTION_LOST_STATE";

  private FakeTimer timer;
  private StubClient client;
  private ScriptedPolicy policy;
  private RecordingPoolEntryView view;
  private RecordingMetrics metrics;
  private List<Outcome> finished;
  private PoolEntryStateMachine machine;

  @BeforeEach
  void setUp() {
    this.timer = new FakeTimer();
    this.client = StubClient.create();
    this.policy = new ScriptedPolicy();
    this.view = RecordingPoolEntryView.create(TAG, IDX, this.policy, this.client.client());
    this.metrics = new RecordingMetrics();
    this.finished = new CopyOnWriteArrayList<>();
    this.machine = newMachine(this.view, this.finished::add);
  }

  /**
   * Checks that a successful connect moves the machine to the running state.
   *
   * <p>The connect future must be completed with the client, the listener must be told about the
   * opened connection exactly once and the policy must be started exactly once.
   */
  @Test
  void testConnectSucceedsAndMachineIsRunning() throws Exception {
    final CompletableFuture<IProtoClient> cf = connect();

    Assertions.assertInstanceOf(RunningState.class, this.machine.state());
    Assertions.assertSame(this.client.client(), cf.get(1, TimeUnit.SECONDS));
    Assertions.assertEquals(1, this.view.listener().connectionOpenedCount());
    Assertions.assertEquals(0, this.view.listener().connectionClosedCount());
    Assertions.assertEquals(1, this.policy.startCalls());
    Assertions.assertEquals(0, this.policy.stopCalls());
    Assertions.assertEquals(1, this.metrics.succeeded.get());
    Assertions.assertEquals(0, this.metrics.failed.get());
    Assertions.assertTrue(this.finished.isEmpty(), "The session must not be finished");
  }

  /**
   * Checks that the connect future does not wait for the availability policy.
   *
   * <p>A slow policy must not delay the connect: the machine waits in the starting state and the
   * client is already handed out.
   */
  @Test
  void testConnectFutureIsCompletedWithoutWaitingForPolicy() {
    final CompletableFuture<Void> policyStart = new CompletableFuture<>();
    this.policy.nextStartReturns(policyStart);

    final CompletableFuture<IProtoClient> cf = connect();

    Assertions.assertInstanceOf(PolicyStartingState.class, this.machine.state());
    Assertions.assertTrue(cf.isDone(), "The connect future must not wait for the policy");
    Assertions.assertFalse(cf.isCompletedExceptionally());

    policyStart.complete(null);

    Assertions.assertInstanceOf(RunningState.class, this.machine.state());
  }

  /** Checks that a group without a user is checked with the first ping, not with authorization. */
  @Test
  void testConnectWithoutUserSendsFirstPing() {
    connect();

    Assertions.assertEquals(1, this.client.connectCalls());
    Assertions.assertEquals(1, this.client.pingCount());
    Assertions.assertEquals(0, this.client.authorizeCalls());
    Assertions.assertEquals(1, this.client.readyCalls());
  }

  /** Checks that a group with a user is authorized instead of the first ping. */
  @Test
  void testConnectWithUserAuthorizes() {
    final RecordingPoolEntryView authView =
        RecordingPoolEntryView.createWithCredentials(
            TAG, IDX, this.policy, this.client.client(), "user", "secret");
    final PoolEntryStateMachine authMachine = newMachine(authView, this.finished::add);

    authMachine.handle(new ConnectEvent(new CompletableFuture<>()));

    Assertions.assertInstanceOf(RunningState.class, authMachine.state());
    Assertions.assertEquals(1, this.client.authorizeCalls());
    Assertions.assertEquals(0, this.client.pingCount());
    Assertions.assertEquals("user", this.client.lastUser());
    Assertions.assertEquals("secret", this.client.lastPassword());
  }

  /**
   * Checks the close from the running state.
   *
   * <p>The policy must be stopped, the connection must be hidden from the load balancer, the client
   * must be closed once and the session must finish as closed by the user.
   */
  @Test
  void testCloseFromRunningFinishesSessionAsClosedByUser() {
    connect();
    final CompletableFuture<Void> closeFuture = new CompletableFuture<>();

    this.machine.handle(new ClientCloseEvent(closeFuture));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(Arrays.asList("start", "stop"), this.policy.calls());
    Assertions.assertEquals(CONNECTION_LOST_STATE, lastStateName());
    Assertions.assertEquals(1, this.client.closeCalls());
    Assertions.assertEquals(1, this.view.listener().connectionClosedCount());
    Assertions.assertTrue(closeFuture.isDone(), "The close future must be completed");
    Assertions.assertTrue(outcome().isClosedByUser());
    Assertions.assertNull(outcome().cause());
  }

  /** Checks that a failed connect step finishes the session without touching the policy. */
  @Test
  void testConnectFailureFinishesSession() {
    final TimeoutException cause = new TimeoutException("connect");
    this.client.connectFails(cause);

    final CompletableFuture<IProtoClient> cf = connect();

    assertConnectFailed(cf, cause);
  }

  /** Checks that a failed authorize/ping step finishes the session. */
  @Test
  void testHandshakeFailureFinishesSession() {
    final TimeoutException cause = new TimeoutException("first ping");
    this.client.nextPingFails(cause);

    final CompletableFuture<IProtoClient> cf = connect();

    assertConnectFailed(cf, cause);
  }

  /** Checks that a failed readiness step finishes the session. */
  @Test
  void testReadinessFailureFinishesSession() {
    final IllegalStateException cause = new IllegalStateException("not ready");
    this.client.readyFails(cause);

    final CompletableFuture<IProtoClient> cf = connect();

    assertConnectFailed(cf, cause);
  }

  /** Checks that an exception thrown by the client synchronously is handled as a connect error. */
  @Test
  void testSynchronousConnectExceptionFinishesSession() {
    final IllegalArgumentException cause = new IllegalArgumentException("bad address");
    this.client.connectThrows(cause);

    final CompletableFuture<IProtoClient> cf = connect();

    assertConnectFailed(cf, cause);
  }

  /**
   * Checks that the connect time is measured exactly once per attempt, no matter how it ended.
   *
   * <p>A leaked sample of a long task timer shows up as an active task forever.
   */
  @Test
  void testConnectTimerIsStoppedOnSuccessAndOnFailure() {
    connect();
    Assertions.assertEquals(1, this.metrics.started.get());
    Assertions.assertEquals(1, this.metrics.stopped.get());

    setUp();
    this.client.connectFails(new TimeoutException("connect"));
    connect();
    Assertions.assertEquals(1, this.metrics.started.get());
    Assertions.assertEquals(1, this.metrics.stopped.get());
  }

  /**
   * Checks that a connection loss during the connect is handled as the connect error exactly once.
   *
   * <p>The client may report the close and fail the connect future for the same reason. The control
   * event comes first, and the later error of the future must be ignored.
   */
  @Test
  void testRemoteCloseWhileConnectingCountsOneConnectError() {
    final CompletableFuture<Void> pending = new CompletableFuture<>();
    this.client.connectReturns(pending);
    final CompletableFuture<IProtoClient> cf = connect();
    Assertions.assertInstanceOf(ConnectingState.class, this.machine.state());

    final IOException cause = new IOException("reset");
    this.machine.handle(new EntryEvent.RemoteCloseEvent(cause));
    pending.completeExceptionally(cause);

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(1, this.metrics.failed.get());
    Assertions.assertSame(cause, outcome().cause());
    Assertions.assertTrue(cf.isCompletedExceptionally());
  }

  /** Checks that a connection loss without a cause during the connect gets a default cause. */
  @Test
  void testRemoteCloseWithoutCauseWhileConnectingGetsDefaultCause() {
    this.client.connectReturns(new CompletableFuture<>());
    connect();

    this.machine.handle(new EntryEvent.RemoteCloseEvent(null));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertInstanceOf(IllegalStateException.class, outcome().cause());
  }

  /**
   * Checks that a late success of the connect does not start the policy of a closed session.
   *
   * <p>The connect future is completed after the session is finished: nobody must wait for the
   * policy any more.
   */
  @Test
  void testLateConnectSuccessAfterCloseDoesNotStartPolicy() {
    final CompletableFuture<Void> pending = new CompletableFuture<>();
    this.client.connectReturns(pending);
    connect();
    this.machine.handle(new EntryEvent.ReconnectEvent(new IllegalStateException("recycle")));

    pending.complete(null);

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(0, this.policy.startCalls());
    Assertions.assertEquals(0, this.metrics.succeeded.get());
  }

  /**
   * Checks that a connection loss is not lost when it races with the success of the connect.
   *
   * <p>The loss is sent from the middle of the transition, so the success of the connect is queued
   * after it. The control event has the priority: the session must end as a connect error.
   */
  @Test
  void testControlEventWinsOverQueuedConnectedEvent() {
    final IOException cause = new IOException("reset");
    this.client.connectAnswers(
        () -> {
          this.machine.handle(new EntryEvent.RemoteCloseEvent(cause));
          return CompletableFuture.completedFuture(null);
        });

    final CompletableFuture<IProtoClient> cf = connect();

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(0, this.metrics.succeeded.get());
    Assertions.assertEquals(1, this.metrics.failed.get());
    Assertions.assertEquals(0, this.policy.startCalls());
    Assertions.assertTrue(cf.isCompletedExceptionally());
    Assertions.assertSame(cause, outcome().cause());
  }

  /**
   * Checks that a failed start of the policy stops the policy and restarts it.
   *
   * <p>The connection stays open and the order of the calls is strict: start, stop, start. The stop
   * receives the cause of the failed start.
   */
  @Test
  void testFailedPolicyStartIsRecycledWithStopAndStart() {
    final IllegalStateException cause = new IllegalStateException("start failed");
    this.policy.nextStartFails(cause);

    connect();

    Assertions.assertInstanceOf(PolicyRestartingState.class, this.machine.state());
    Assertions.assertEquals(Arrays.asList("start", "stop"), this.policy.calls());
    Assertions.assertSame(cause, this.policy.stopCauses().get(0));
    Assertions.assertEquals(1, this.policy.backoffCalls());
    Assertions.assertEquals(1, this.timer.pendingCount(), "The restart must wait for the timer");

    this.timer.fireNext();

    Assertions.assertInstanceOf(RunningState.class, this.machine.state());
    Assertions.assertEquals(Arrays.asList("start", "stop", "start"), this.policy.calls());
    Assertions.assertEquals(0, this.client.closeCalls(), "The client must stay open");
    Assertions.assertTrue(this.finished.isEmpty());
  }

  /** Checks that an exception thrown by {@code start} synchronously is handled like a failure. */
  @Test
  void testSynchronousPolicyStartExceptionIsRecycled() {
    this.policy.nextStartThrows(new IllegalStateException("start threw"));

    connect();

    Assertions.assertInstanceOf(PolicyRestartingState.class, this.machine.state());
    Assertions.assertEquals(1, this.policy.stopCalls());
  }

  /** Checks that the restart waits for the backoff given by the policy. */
  @Test
  void testRestartWaitsForPolicyBackoff() {
    this.policy.backoff(Duration.ofSeconds(5)).nextStartFails(new IllegalStateException("x"));

    connect();

    Assertions.assertEquals(1, this.policy.startCalls(), "The policy must not restart at once");
    Assertions.assertEquals(5_000, this.timer.lastScheduled().delayMillis());

    this.timer.fireNext();

    Assertions.assertEquals(2, this.policy.startCalls());
  }

  /** Checks that an absent or failing backoff is replaced with zero. */
  @Test
  void testNullAndFailingBackoffAreReplacedWithZero() {
    this.policy.backoff(null).nextStartFails(new IllegalStateException("x"));
    connect();
    Assertions.assertInstanceOf(PolicyRestartingState.class, this.machine.state());
    Assertions.assertEquals(0, this.timer.lastScheduled().delayMillis());

    setUp();
    this.policy.backoffThrows(new IllegalStateException("backoff"));
    this.policy.nextStartFails(new IllegalStateException("x"));
    connect();
    Assertions.assertInstanceOf(PolicyRestartingState.class, this.machine.state());
    Assertions.assertEquals(0, this.timer.lastScheduled().delayMillis());
  }

  /** Checks that a failed stop does not break the close. */
  @Test
  void testFailedPolicyStopDoesNotBreakClose() {
    connect();
    this.policy.nextStopFails(new IllegalStateException("stop failed"));

    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(1, this.client.closeCalls());
  }

  /** Checks that a stop that throws synchronously does not break the close. */
  @Test
  void testSynchronousPolicyStopExceptionDoesNotBreakClose() {
    connect();
    this.policy.nextStopThrows(new IllegalStateException("stop threw"));

    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(1, this.client.closeCalls());
  }

  /** Checks that a failed stop of a failed start does not break the restart. */
  @Test
  void testFailedStopDuringRestartStillRestarts() {
    this.policy.nextStartFails(new IllegalStateException("start"));
    this.policy.nextStopFails(new IllegalStateException("stop"));

    connect();

    Assertions.assertInstanceOf(PolicyRestartingState.class, this.machine.state());
    this.timer.fireNext();
    Assertions.assertInstanceOf(RunningState.class, this.machine.state());
  }

  /** Checks that the policy is never stopped if it has never been started. */
  @Test
  void testPolicyIsNotStoppedIfItWasNotStarted() {
    this.client.connectFails(new TimeoutException("connect"));

    connect();

    Assertions.assertEquals(0, this.policy.startCalls());
    Assertions.assertEquals(0, this.policy.stopCalls());
  }

  /**
   * Checks that the policy is stopped exactly once, however many reasons come while it stops.
   *
   * <p>The stop is slow. Several reasons to finish the session come during it: they must be
   * remembered, and the stop must not be called again.
   */
  @Test
  void testPolicyIsStoppedOnceWhileStopIsInFlight() {
    connect();
    final CompletableFuture<Void> policyStop = new CompletableFuture<>();
    this.policy.nextStopReturns(policyStop);

    this.machine.handle(new EntryEvent.ReconnectEvent(new IllegalStateException("first")));
    this.machine.handle(new EntryEvent.ReconnectEvent(new IllegalStateException("second")));
    this.machine.handle(new EntryEvent.RemoteCloseEvent(new IOException("third")));
    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));

    Assertions.assertInstanceOf(PolicyStoppingState.class, this.machine.state());
    Assertions.assertEquals(1, this.policy.stopCalls());

    policyStop.complete(null);

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(1, this.policy.stopCalls());
    Assertions.assertEquals(1, this.client.closeCalls());
  }

  /** Checks that a late result of the start is ignored once the session is being finished. */
  @Test
  void testLatePolicyStartResultIsIgnoredWhileStopping() {
    final CompletableFuture<Void> policyStart = new CompletableFuture<>();
    this.policy.nextStartReturns(policyStart);
    final CompletableFuture<Void> policyStop = new CompletableFuture<>();
    this.policy.nextStopReturns(policyStop);
    connect();
    Assertions.assertInstanceOf(PolicyStartingState.class, this.machine.state());

    this.machine.handle(new EntryEvent.ReconnectEvent(new IllegalStateException("recycle")));
    Assertions.assertInstanceOf(PolicyStoppingState.class, this.machine.state());
    policyStart.complete(null);

    Assertions.assertInstanceOf(
        PolicyStoppingState.class,
        this.machine.state(),
        "A late start must not bring the machine to the running state");

    policyStop.complete(null);

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
  }

  /** Checks that the close during the stop that follows a failed start prevents the restart. */
  @Test
  void testCloseDuringStopAfterFailedStartPreventsRestart() {
    this.policy.nextStartFails(new IllegalStateException("start"));
    final CompletableFuture<Void> policyStop = new CompletableFuture<>();
    this.policy.nextStopReturns(policyStop);
    connect();
    Assertions.assertInstanceOf(PolicyStoppingState.class, this.machine.state());

    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));
    policyStop.complete(null);

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(0, this.policy.backoffCalls(), "The policy must not be restarted");
    Assertions.assertEquals(1, this.policy.startCalls());
    Assertions.assertTrue(outcome().isClosedByUser());
  }

  /** Checks that the close while the restart waits for the backoff cancels the timer. */
  @Test
  void testCloseWhileWaitingForBackoffCancelsTimer() {
    this.policy.backoff(Duration.ofSeconds(5)).nextStartFails(new IllegalStateException("x"));
    connect();
    final FakeTimeout backoff = this.timer.lastScheduled();
    Assertions.assertInstanceOf(PolicyRestartingState.class, this.machine.state());

    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertTrue(backoff.isCancelled(), "The backoff timer must be cancelled");
    Assertions.assertEquals(1, this.policy.startCalls());
  }

  /** Checks that a backoff that fires after the close is ignored. */
  @Test
  void testStaleBackoffAfterCloseIsIgnored() {
    this.policy.backoff(Duration.ofSeconds(5)).nextStartFails(new IllegalStateException("x"));
    connect();
    final FakeTimeout backoff = this.timer.lastScheduled();
    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));

    backoff.fire();

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(1, this.policy.startCalls());
  }

  /** Checks that a close of a fresh machine finishes it at once and touches nothing. */
  @Test
  void testCloseInInitStateFinishesImmediately() {
    final CompletableFuture<Void> closeFuture = new CompletableFuture<>();

    this.machine.handle(new ClientCloseEvent(closeFuture));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertTrue(closeFuture.isDone());
    Assertions.assertEquals(0, this.client.connectCalls());
    Assertions.assertEquals(0, this.policy.startCalls());
    Assertions.assertEquals(0, this.policy.stopCalls());
    Assertions.assertTrue(outcome().isClosedByUser());
  }

  /** Checks that a connection loss and a reconnect request are meaningless before the connect. */
  @Test
  void testRemoteCloseAndReconnectInInitStateAreIgnored() {
    this.machine.handle(new EntryEvent.RemoteCloseEvent(new IOException("x")));
    this.machine.handle(new EntryEvent.ReconnectEvent(new IOException("y")));

    Assertions.assertInstanceOf(InitState.class, this.machine.state());
    Assertions.assertTrue(this.finished.isEmpty());
  }

  /** Checks that a connect request after the close fails the connect future. */
  @Test
  void testConnectAfterCloseFailsWithPoolClosedException() {
    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));
    final CompletableFuture<IProtoClient> cf = new CompletableFuture<>();

    this.machine.handle(new ConnectEvent(cf));

    Assertions.assertTrue(cf.isCompletedExceptionally());
    final ExecutionException e = Assertions.assertThrows(ExecutionException.class, cf::get);
    Assertions.assertInstanceOf(PoolClosedException.class, e.getCause());
    Assertions.assertEquals(0, this.client.connectCalls());
  }

  /** Checks the close while connecting: the policy must not be touched. */
  @Test
  void testCloseWhileConnectingFinishesAsClosedByUser() {
    this.client.connectReturns(new CompletableFuture<>());
    connect();

    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertTrue(outcome().isClosedByUser());
    Assertions.assertEquals(0, this.policy.startCalls());
    Assertions.assertEquals(1, this.client.closeCalls());
  }

  /** Checks that a reconnect request while connecting recycles the session with its cause. */
  @Test
  void testReconnectWhileConnectingFinishesAsFailed() {
    this.client.connectReturns(new CompletableFuture<>());
    connect();
    final IllegalStateException cause = new IllegalStateException("recycle");

    this.machine.handle(new EntryEvent.ReconnectEvent(cause));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertFalse(outcome().isClosedByUser());
    Assertions.assertSame(cause, outcome().cause());
  }

  /** Checks that a connection loss from the running state finishes the session as failed. */
  @Test
  void testRemoteCloseWhileRunningFinishesAsFailed() {
    connect();
    final IOException cause = new IOException("reset");

    this.machine.handle(new EntryEvent.RemoteCloseEvent(cause));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertSame(cause, outcome().cause());
    Assertions.assertEquals(Arrays.asList("start", "stop"), this.policy.calls());
    Assertions.assertSame(cause, this.policy.stopCauses().get(0));
    Assertions.assertEquals(CONNECTION_LOST_STATE, lastStateName());
  }

  /** Checks that a reconnect without a cause finishes the session as failed with no cause. */
  @Test
  void testReconnectWithoutCauseFinishesAsFailedWithoutCause() {
    connect();

    this.machine.handle(new EntryEvent.ReconnectEvent(null));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertFalse(outcome().isClosedByUser());
    Assertions.assertNull(outcome().cause());
  }

  /** Checks that the first reason of the finish wins when the policy is being stopped. */
  @Test
  void testFirstReasonWinsReconnectThenClose() {
    connect();
    final CompletableFuture<Void> policyStop = new CompletableFuture<>();
    this.policy.nextStopReturns(policyStop);
    final IllegalStateException first = new IllegalStateException("first");
    final CompletableFuture<Void> closeFuture = new CompletableFuture<>();

    this.machine.handle(new EntryEvent.ReconnectEvent(first));
    this.machine.handle(new ClientCloseEvent(closeFuture));
    policyStop.complete(null);

    Assertions.assertSame(first, outcome().cause());
    Assertions.assertFalse(outcome().isClosedByUser());
    Assertions.assertTrue(closeFuture.isDone(), "The close future must still be completed");
  }

  /** Checks that the first reason wins in the opposite order: the close, then the reconnect. */
  @Test
  void testFirstReasonWinsCloseThenReconnect() {
    connect();
    final CompletableFuture<Void> policyStop = new CompletableFuture<>();
    this.policy.nextStopReturns(policyStop);

    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));
    this.machine.handle(new EntryEvent.ReconnectEvent(new IllegalStateException("late")));
    policyStop.complete(null);

    Assertions.assertTrue(outcome().isClosedByUser());
    Assertions.assertNull(outcome().cause());
  }

  /** Checks that repeated closes of a closed machine only complete their futures. */
  @Test
  void testRepeatedCloseOfClosedMachineCompletesFutures() {
    connect();
    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));
    final CompletableFuture<Void> again = new CompletableFuture<>();

    this.machine.handle(new ClientCloseEvent(again));
    this.machine.handle(new EntryEvent.RemoteCloseEvent(new IOException("stale")));
    this.machine.handle(new EntryEvent.ReconnectEvent(new IOException("stale")));

    Assertions.assertTrue(again.isDone());
    Assertions.assertEquals(1, this.finished.size(), "The session must be finished once");
    Assertions.assertEquals(1, this.client.closeCalls(), "The client must be closed once");
    Assertions.assertEquals(1, this.view.listener().connectionClosedCount());
  }

  /** Checks that a client that cannot be closed does not stop the machine in the closing state. */
  @Test
  void testClientCloseFailureStillFinishesSession() {
    connect();
    this.client.closeThrows(new IOException("close failed"));

    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(1, this.client.closeCalls());
    Assertions.assertEquals(1, this.finished.size());
  }

  /** Checks that a failing finish callback does not break the machine. */
  @Test
  void testFailingFinishCallbackIsSwallowed() {
    final PoolEntryStateMachine failing =
        newMachine(
            this.view,
            o -> {
              throw new IllegalStateException("callback failed");
            });

    Assertions.assertDoesNotThrow(
        () -> failing.handle(new ClientCloseEvent(new CompletableFuture<>())));

    Assertions.assertInstanceOf(ClosedState.class, failing.state());
  }

  /**
   * Checks that concurrent reasons to finish the session end it exactly once.
   *
   * <p>Many threads recycle, close and report a connection loss at the same time. The session must
   * be finished once, the client must be closed once and the policy must be stopped once.
   */
  @Test
  void testConcurrentFinishReasonsFinishSessionOnce() throws Exception {
    connect();
    final int threads = 16;
    final ExecutorService pool = Executors.newFixedThreadPool(threads);
    final CountDownLatch start = new CountDownLatch(1);
    final List<CompletableFuture<Void>> closeFutures = new ArrayList<>();
    try {
      final List<CompletableFuture<Void>> tasks = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        final int n = i;
        final CompletableFuture<Void> closeFuture = new CompletableFuture<>();
        closeFutures.add(closeFuture);
        tasks.add(
            CompletableFuture.runAsync(
                () -> {
                  await(start);
                  switch (n % 3) {
                    case 0:
                      this.machine.handle(new ClientCloseEvent(closeFuture));
                      break;
                    case 1:
                      this.machine.handle(new EntryEvent.ReconnectEvent(new IOException("r")));
                      break;
                    default:
                      this.machine.handle(new EntryEvent.RemoteCloseEvent(new IOException("c")));
                  }
                },
                pool));
      }
      start.countDown();
      CompletableFuture.allOf(tasks.toArray(new CompletableFuture<?>[0])).get(5, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertEquals(1, this.finished.size());
    Assertions.assertEquals(1, this.client.closeCalls());
    Assertions.assertEquals(1, this.policy.stopCalls());
    Assertions.assertEquals(1, this.view.listener().connectionClosedCount());
    for (int i = 0; i < threads; i += 3) {
      Assertions.assertTrue(closeFutures.get(i).isDone(), "The close future must be completed");
    }
  }

  /**
   * Checks that an exception thrown by a state handler recycles the session instead of breaking it.
   *
   * <p>The metrics fail on the successful connect, so the handler of the connected event throws.
   * The machine must treat it as a reason to recycle the session: it finishes with the exception as
   * the cause, the policy is not started, the client is closed and the connect future fails.
   */
  @Test
  void testExceptionInHandlerRecyclesSessionWithItAsCause() {
    final IllegalStateException failure = new IllegalStateException("metrics failed");
    this.metrics.succeededFailure = failure;

    final CompletableFuture<IProtoClient> cf = connect();

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertSame(failure, outcome().cause());
    Assertions.assertFalse(outcome().isClosedByUser());
    Assertions.assertTrue(cf.isCompletedExceptionally(), "The connect future must fail");
    Assertions.assertEquals(0, this.policy.startCalls());
    Assertions.assertEquals(1, this.client.closeCalls());
    Assertions.assertEquals(1, this.view.listener().connectionClosedCount());
  }

  /** Checks that an exception from the view while the connect is reported recycles the session. */
  @Test
  void testExceptionFromViewEmitWhileConnectedRecyclesSession() {
    final IllegalStateException failure = new IllegalStateException("emit failed");
    this.view.failEmitOnCall(1, failure);

    final CompletableFuture<IProtoClient> cf = connect();

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertSame(failure, outcome().cause());
    Assertions.assertTrue(cf.isCompletedExceptionally());
    Assertions.assertEquals(0, this.policy.startCalls());
    Assertions.assertEquals(1, this.client.closeCalls());
  }

  /**
   * Checks that an exception thrown by the entry action of a state recycles the session.
   *
   * <p>The view fails to give the client, so the connecting state throws before it uses the client.
   * The closing state must survive the same failure: it cannot close a client it cannot get.
   */
  @Test
  void testExceptionInEntryActionRecyclesSession() {
    final IllegalStateException failure = new IllegalStateException("no client");
    this.view.failClient(failure);

    final CompletableFuture<IProtoClient> cf = connect();

    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertSame(failure, outcome().cause());
    Assertions.assertTrue(cf.isCompletedExceptionally());
    Assertions.assertEquals(0, this.client.connectCalls());
    Assertions.assertEquals(0, this.policy.startCalls());
  }

  /**
   * Checks that a timer that cannot schedule the policy restart recycles the session.
   *
   * <p>The policy start fails, so the machine must schedule the restart, but the timer throws. The
   * session must not hang in the restarting state: it finishes with the exception of the timer as
   * the cause, the policy has been stopped once and the client is closed.
   */
  @Test
  void testTimerFailureWhileSchedulingRestartRecyclesSession() {
    this.policy.nextStartFails(new IllegalStateException("start failed"));
    final PoolEntryStateMachine brokenTimerMachine =
        newMachine(this.view, new FlakyTimer(this.timer, 1), this.finished::add);

    final CompletableFuture<IProtoClient> cf = connect(brokenTimerMachine);

    Assertions.assertInstanceOf(ClosedState.class, brokenTimerMachine.state());
    Assertions.assertEquals("the timer is broken", outcome().cause().getMessage());
    Assertions.assertEquals(Arrays.asList("start", "stop"), this.policy.calls());
    Assertions.assertEquals(1, this.client.closeCalls());
    Assertions.assertEquals(CONNECTION_LOST_STATE, lastStateName());
    Assertions.assertFalse(cf.isCompletedExceptionally(), "The client had been connected");
    Assertions.assertEquals(0, this.timer.pendingCount(), "No restart must be left pending");
  }

  /**
   * Checks that a view that fails to hide the connection does not leave the session in the closing
   * state.
   *
   * <p>The closing state hides the connection first. If it throws, the client must still be closed
   * and the session must still be finished: otherwise the entry never reconnects and a close waits
   * forever.
   */
  @Test
  void testChangeStateFailureInClosingStillFinishesSession() {
    this.view.failChangeStateWhen(
        s -> CONNECTION_LOST_STATE.equals(s.name()),
        new IllegalStateException("changeState failed"));
    connect();
    final CompletableFuture<Void> closeFuture = new CompletableFuture<>();

    this.machine.handle(new ClientCloseEvent(closeFuture));

    Assertions.assertInstanceOf(
        ClosedState.class, this.machine.state(), "The session must not hang in CLOSING");
    Assertions.assertEquals(1, this.finished.size());
    Assertions.assertEquals(1, this.client.closeCalls());
    Assertions.assertTrue(closeFuture.isDone(), "The close future must be completed");
  }

  /**
   * Checks that a failing notification of the listener does not prevent the session from finishing.
   *
   * <p>The final state notifies the listener first. If it throws, the futures must still be
   * completed and the finish callback must still be called: the entry relies on it to reconnect.
   */
  @Test
  void testEmitFailureInClosedStillFinishesSession() {
    this.view.failEmitOnCall(2, new IllegalStateException("emit"));
    connect();
    final CompletableFuture<Void> closeFuture = new CompletableFuture<>();

    this.machine.handle(new ClientCloseEvent(closeFuture));

    Assertions.assertEquals(1, this.finished.size(), "The finish callback must be called");
    Assertions.assertTrue(closeFuture.isDone(), "The close future must be completed");
    Assertions.assertTrue(outcome().isClosedByUser());
  }

  /** Checks that the address, the timeout and the graceful shutdown flag reach the client. */
  @Test
  void testConnectPassesAddressTimeoutAndGracefulShutdownToClient() {
    final PoolEntryStateMachine custom =
        new PoolEntryStateMachine(
            this.view,
            this.policy,
            this.timer,
            2_500L,
            false,
            ConnectionMetrics.NOOP,
            this.finished::add);

    custom.handle(new ConnectEvent(new CompletableFuture<>()));

    Mockito.verify(this.client.client())
        .connect(this.view.metadata().settings().getAddress(), 2_500L, false);
  }

  /** Checks that the first check of a connection without a user is the short ping. */
  @Test
  void testFirstPingUsesFirstPingOptions() {
    connect();

    Mockito.verify(this.client.client()).ping(PoolEntryStateMachine.FIRST_PING_OPTS);
  }

  /** Checks that the authorization gets the user, the password and the auth type of the group. */
  @Test
  void testAuthorizePassesCredentialsAndAuthType() {
    final RecordingPoolEntryView authView =
        RecordingPoolEntryView.createWithCredentials(
            TAG, IDX, this.policy, this.client.client(), "user", "secret");
    final PoolEntryStateMachine authMachine = newMachine(authView, this.finished::add);

    authMachine.handle(new ConnectEvent(new CompletableFuture<>()));

    Mockito.verify(this.client.client())
        .authorize("user", "secret", authView.metadata().settings().getAuthType());
  }

  /**
   * Checks that a machine works without metrics.
   *
   * <p>The metrics are optional: a missing one must be replaced with a stub that does nothing.
   */
  @Test
  void testMachineWorksWithoutMetrics() {
    final PoolEntryStateMachine noMetrics =
        new PoolEntryStateMachine(
            this.view, this.policy, this.timer, 1_000L, true, null, this.finished::add);

    noMetrics.handle(new ConnectEvent(new CompletableFuture<>()));

    Assertions.assertInstanceOf(RunningState.class, noMetrics.state());
  }

  /** Checks that every required argument of the constructor is checked. */
  @Test
  void testConstructorRejectsNullArguments() {
    final Consumer<Outcome> callback = this.finished::add;

    Assertions.assertThrows(
        NullPointerException.class,
        () ->
            new PoolEntryStateMachine(
                null, this.policy, this.timer, 1_000L, true, this.metrics, callback));
    Assertions.assertThrows(
        NullPointerException.class,
        () ->
            new PoolEntryStateMachine(
                this.view, null, this.timer, 1_000L, true, this.metrics, callback));
    Assertions.assertThrows(
        NullPointerException.class,
        () ->
            new PoolEntryStateMachine(
                this.view, this.policy, null, 1_000L, true, this.metrics, callback));
    Assertions.assertThrows(
        NullPointerException.class,
        () ->
            new PoolEntryStateMachine(
                this.view, this.policy, this.timer, 1_000L, true, this.metrics, null));
  }

  /** Checks that a null event is ignored. */
  @Test
  void testNullEventIsIgnored() {
    connect();

    Assertions.assertDoesNotThrow(() -> this.machine.handle(null));

    Assertions.assertInstanceOf(RunningState.class, this.machine.state());
  }

  /** Checks that the policy is stopped without a cause when the entry is closed on purpose. */
  @Test
  void testPolicyStopGetsNoCauseWhenClosedByUser() {
    connect();

    this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));

    Assertions.assertEquals(1, this.policy.stopCauses().size());
    Assertions.assertNull(this.policy.stopCauses().get(0));
  }

  /** Checks that the policy gets the cause of the reconnect request. */
  @Test
  void testPolicyStopGetsCauseOfReconnect() {
    connect();
    final IllegalStateException cause = new IllegalStateException("recycle");

    this.machine.handle(new EntryEvent.ReconnectEvent(cause));

    Assertions.assertSame(cause, this.policy.stopCauses().get(0));
  }

  /**
   * Checks that a cause wrapped by the futures is unwrapped.
   *
   * <p>The client reports errors wrapped into {@code CompletionException}: the listeners and the
   * policy must see the original one.
   */
  @Test
  void testWrappedCausesAreUnwrapped() {
    connect();
    final IOException cause = new IOException("reset");

    this.machine.handle(new EntryEvent.RemoteCloseEvent(new CompletionException(cause)));

    Assertions.assertSame(cause, outcome().cause());
    Assertions.assertSame(cause, this.policy.stopCauses().get(0));
  }

  /** Checks that a connect failure wrapped by the futures is unwrapped. */
  @Test
  void testWrappedConnectFailureIsUnwrapped() {
    final TimeoutException cause = new TimeoutException("connect");
    this.client.connectFails(new CompletionException(cause));

    connect();

    Assertions.assertSame(cause, outcome().cause());
  }

  /**
   * Checks several restart cycles in a row.
   *
   * <p>The policy start fails twice and then succeeds: each failure is followed by a stop with its
   * own cause and by a new backoff.
   */
  @Test
  void testPolicyIsRestartedSeveralTimes() {
    final IllegalStateException first = new IllegalStateException("first");
    final IllegalStateException second = new IllegalStateException("second");
    this.policy.nextStartFails(first).nextStartFails(second);

    connect();
    this.timer.fireNext();

    Assertions.assertInstanceOf(PolicyRestartingState.class, this.machine.state());
    this.timer.fireNext();

    Assertions.assertInstanceOf(RunningState.class, this.machine.state());
    Assertions.assertEquals(
        Arrays.asList("start", "stop", "start", "stop", "start"), this.policy.calls());
    Assertions.assertEquals(Arrays.asList(first, second), this.policy.stopCauses());
    Assertions.assertEquals(2, this.policy.backoffCalls());
  }

  private CompletableFuture<IProtoClient> connect(PoolEntryStateMachine target) {
    final CompletableFuture<IProtoClient> cf = new CompletableFuture<>();
    target.handle(new ConnectEvent(cf));
    return cf;
  }

  private PoolEntryStateMachine newMachine(PoolEntryView entryView, Consumer<Outcome> onFinished) {
    return newMachine(entryView, this.timer, onFinished);
  }

  private PoolEntryStateMachine newMachine(
      PoolEntryView entryView, Timer machineTimer, Consumer<Outcome> onFinished) {
    return new PoolEntryStateMachine(
        entryView, this.policy, machineTimer, 1_000L, true, this.metrics, onFinished);
  }

  private CompletableFuture<IProtoClient> connect() {
    final CompletableFuture<IProtoClient> cf = new CompletableFuture<>();
    this.machine.handle(new ConnectEvent(cf));
    return cf;
  }

  private Outcome outcome() {
    Assertions.assertEquals(1, this.finished.size(), "The session must be finished exactly once");
    return this.finished.get(0);
  }

  private String lastStateName() {
    final List<String> names = this.view.stateChangeNames();
    return names.isEmpty() ? null : names.get(names.size() - 1);
  }

  private void assertConnectFailed(CompletableFuture<IProtoClient> cf, Throwable cause) {
    Assertions.assertInstanceOf(ClosedState.class, this.machine.state());
    Assertions.assertTrue(cf.isCompletedExceptionally(), "The connect future must fail");
    final ExecutionException e = Assertions.assertThrows(ExecutionException.class, cf::get);
    Assertions.assertSame(cause, e.getCause());
    Assertions.assertSame(cause, outcome().cause());
    Assertions.assertFalse(outcome().isClosedByUser());
    Assertions.assertEquals(1, this.metrics.failed.get());
    Assertions.assertEquals(0, this.metrics.succeeded.get());
    Assertions.assertEquals(0, this.policy.startCalls());
    Assertions.assertEquals(0, this.policy.stopCalls());
    Assertions.assertEquals(1, this.client.closeCalls());
    Assertions.assertEquals(1, this.view.listener().connectionClosedCount());
    Assertions.assertEquals(0, this.view.listener().connectionOpenedCount());
    Assertions.assertEquals(CONNECTION_LOST_STATE, lastStateName());
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  /** Counts the metric calls of the machine. */
  private static final class RecordingMetrics implements ConnectionMetrics {

    final AtomicInteger started = new AtomicInteger();
    final AtomicInteger stopped = new AtomicInteger();
    final AtomicInteger succeeded = new AtomicInteger();
    final AtomicInteger failed = new AtomicInteger();
    volatile RuntimeException succeededFailure;

    @Override
    public LongTaskTimer.Sample startConnectTimer() {
      this.started.incrementAndGet();
      return null;
    }

    @Override
    public void stopConnectTimer(LongTaskTimer.Sample sample) {
      this.stopped.incrementAndGet();
    }

    @Override
    public void connectSucceeded() {
      this.succeeded.incrementAndGet();
      final RuntimeException failure = this.succeededFailure;
      if (failure != null) {
        throw failure;
      }
    }

    @Override
    public void connectFailed(Throwable cause) {
      this.failed.incrementAndGet();
    }
  }
}
