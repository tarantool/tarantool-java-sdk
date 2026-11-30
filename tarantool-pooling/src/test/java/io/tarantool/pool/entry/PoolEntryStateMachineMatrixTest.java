/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.tarantool.pool.entry.EntryEvent.BackoffElapsedEvent;
import io.tarantool.pool.entry.EntryEvent.ClientCloseEvent;
import io.tarantool.pool.entry.EntryEvent.ClosedEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectErrorEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectedEvent;
import io.tarantool.pool.entry.EntryEvent.PolicyStartErrorEvent;
import io.tarantool.pool.entry.EntryEvent.PolicyStartedEvent;
import io.tarantool.pool.entry.EntryEvent.PolicyStoppedEvent;
import io.tarantool.pool.entry.EntryEvent.ReconnectEvent;
import io.tarantool.pool.entry.EntryEvent.RemoteCloseEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.Outcome;
import io.tarantool.pool.support.FakeTimer;
import io.tarantool.pool.support.RecordingPoolEntryView;
import io.tarantool.pool.support.ScriptedPolicy;
import io.tarantool.pool.support.StubClient;

/**
 * The matrix test of {@link PoolEntryStateMachine}: every event is sent to every state.
 *
 * <p>Each cell checks two things. First, the state the machine moves to after the event (events
 * that are meaningless for a state must be ignored, so the state does not change). Second, the
 * invariants that must hold whatever has happened: after a close request the machine always reaches
 * the final state, the session is finished exactly once, the close future is completed, the client
 * is closed at most once and every start of the policy is paired with a stop.
 *
 * <p>The stubs complete the futures at once, so the machine passes the transient states inside a
 * single {@code handle} call. The states where the machine has to wait are prepared with pending
 * futures, which the test completes in the end.
 */
@Timeout(value = 10, unit = TimeUnit.SECONDS)
@TestInstance(Lifecycle.PER_METHOD)
@Execution(ExecutionMode.SAME_THREAD)
public class PoolEntryStateMachineMatrixTest {

  /** The states the machine is prepared in. The transient closing state cannot be observed. */
  enum Setup {
    INIT,
    CONNECTING,
    POLICY_STARTING,
    RUNNING,
    /** The policy is being stopped because the session is being finished. */
    POLICY_STOPPING_FINISHING,
    /** The policy is being stopped after a failed start and will be restarted. */
    POLICY_STOPPING_AFTER_FAILED_START,
    POLICY_RESTARTING,
    CLOSED
  }

  /** The events the machine may receive. */
  enum Ev {
    CONNECT,
    CONNECTED,
    CONNECT_ERROR,
    POLICY_STARTED,
    POLICY_START_ERROR,
    POLICY_STOPPED,
    BACKOFF_ELAPSED,
    CLOSED_EVENT,
    REMOTE_CLOSE,
    RECONNECT,
    CLIENT_CLOSE;

    boolean isControl() {
      return this == REMOTE_CLOSE || this == RECONNECT || this == CLIENT_CLOSE;
    }
  }

  private StubClient client;
  private ScriptedPolicy policy;
  private List<Outcome> finished;
  private PoolEntryStateMachine machine;
  private final List<CompletableFuture<Void>> pending = new CopyOnWriteArrayList<>();

  @BeforeEach
  void setUp() {
    FakeTimer timer = new FakeTimer();
    this.client = StubClient.create();
    this.policy = new ScriptedPolicy();
    RecordingPoolEntryView view =
        RecordingPoolEntryView.create("node-a", 0, this.policy, this.client.client());
    this.finished = new CopyOnWriteArrayList<>();
    this.machine =
        new PoolEntryStateMachine(
            view, this.policy, timer, 1_000L, true, ConnectionMetrics.NOOP, this.finished::add);
  }

  static Stream<Arguments> dataForTestEventInState() {
    final Stream.Builder<Arguments> cells = Stream.builder();
    for (final Setup setup : Setup.values()) {
      for (final Ev event : Ev.values()) {
        cells.add(Arguments.of(setup, event));
      }
    }
    return cells.build();
  }

  @ParameterizedTest(name = "{0} + {1}")
  @MethodSource("dataForTestEventInState")
  void testEventInState(Setup setup, Ev event) {
    prepare(setup);
    Assertions.assertInstanceOf(
        initialState(setup), this.machine.state(), "The machine is prepared in a wrong state");

    Assertions.assertDoesNotThrow(() -> this.machine.handle(create(event)));

    Assertions.assertInstanceOf(
        expected(setup, event),
        this.machine.state(),
        "Wrong state after " + event + " in " + setup);

    assertCanBeClosed();
  }

  /*
   **********************************************************
   * The expected transitions
   **********************************************************
   */

  private static Class<? extends EntryState> initialState(Setup setup) {
    switch (setup) {
      case INIT:
        return InitState.class;
      case CONNECTING:
        return ConnectingState.class;
      case POLICY_STARTING:
        return PolicyStartingState.class;
      case RUNNING:
        return RunningState.class;
      case POLICY_STOPPING_FINISHING:
      case POLICY_STOPPING_AFTER_FAILED_START:
        return PolicyStoppingState.class;
      case POLICY_RESTARTING:
        return PolicyRestartingState.class;
      default:
        return ClosedState.class;
    }
  }

  /**
   * The state after the event. The stubs complete the futures at once, so a transition that goes
   * through the transient states ends in the state that follows them.
   */
  private static Class<? extends EntryState> expected(Setup setup, Ev event) {
    switch (setup) {
      case INIT:
        if (event == Ev.CONNECT) {
          // connect, start of the policy: everything completes at once
          return RunningState.class;
        }
        return event == Ev.CLIENT_CLOSE ? ClosedState.class : InitState.class;
      case CONNECTING:
        if (event == Ev.CONNECTED) {
          return RunningState.class;
        }
        return event == Ev.CONNECT_ERROR || event.isControl()
            ? ClosedState.class
            : ConnectingState.class;
      case POLICY_STARTING:
        if (event == Ev.POLICY_STARTED) {
          return RunningState.class;
        }
        if (event == Ev.POLICY_START_ERROR) {
          // the stop completes at once, so the machine waits for the restart backoff
          return PolicyRestartingState.class;
        }
        return event.isControl() ? ClosedState.class : PolicyStartingState.class;
      case RUNNING:
        return event.isControl() ? ClosedState.class : RunningState.class;
      case POLICY_STOPPING_FINISHING:
        // the outcome is known: the end of the stop leads to the close
        return event == Ev.POLICY_STOPPED ? ClosedState.class : PolicyStoppingState.class;
      case POLICY_STOPPING_AFTER_FAILED_START:
        // no outcome yet: the end of the stop leads to the restart, the control events are only
        // remembered
        return event == Ev.POLICY_STOPPED ? PolicyRestartingState.class : PolicyStoppingState.class;
      case POLICY_RESTARTING:
        if (event == Ev.BACKOFF_ELAPSED) {
          return RunningState.class;
        }
        return event.isControl() ? ClosedState.class : PolicyRestartingState.class;
      default:
        return ClosedState.class;
    }
  }

  /*
   **********************************************************
   * The preparation of the states and the events
   **********************************************************
   */

  private void prepare(Setup setup) {
    switch (setup) {
      case INIT:
        break;
      case CONNECTING:
        this.client.connectReturns(pendingFuture());
        connect();
        break;
      case POLICY_STARTING:
        this.policy.nextStartReturns(pendingFuture());
        connect();
        break;
      case RUNNING:
        connect();
        break;
      case POLICY_STOPPING_FINISHING:
        connect();
        this.policy.nextStopReturns(pendingFuture());
        this.machine.handle(new ReconnectEvent(new IllegalStateException("first")));
        break;
      case POLICY_STOPPING_AFTER_FAILED_START:
        this.policy.nextStartFails(new IllegalStateException("start failed"));
        this.policy.nextStopReturns(pendingFuture());
        connect();
        break;
      case POLICY_RESTARTING:
        this.policy.backoff(Duration.ofSeconds(5));
        this.policy.nextStartFails(new IllegalStateException("start failed"));
        connect();
        break;
      default:
        connect();
        this.machine.handle(new ClientCloseEvent(new CompletableFuture<>()));
    }
  }

  private static EntryEvent create(Ev event) {
    switch (event) {
      case CONNECT:
        return new ConnectEvent(new CompletableFuture<>());
      case CONNECTED:
        return ConnectedEvent.INSTANCE;
      case CONNECT_ERROR:
        return new ConnectErrorEvent(new IllegalStateException("connect failed"));
      case POLICY_STARTED:
        return PolicyStartedEvent.INSTANCE;
      case POLICY_START_ERROR:
        return new PolicyStartErrorEvent(new IllegalStateException("start failed"));
      case POLICY_STOPPED:
        return new PolicyStoppedEvent(null);
      case BACKOFF_ELAPSED:
        return BackoffElapsedEvent.INSTANCE;
      case CLOSED_EVENT:
        return ClosedEvent.INSTANCE;
      case REMOTE_CLOSE:
        return new RemoteCloseEvent(new IllegalStateException("remote close"));
      case RECONNECT:
        return new ReconnectEvent(new IllegalStateException("reconnect"));
      default:
        return new ClientCloseEvent(new CompletableFuture<>());
    }
  }

  private CompletableFuture<Void> pendingFuture() {
    final CompletableFuture<Void> future = new CompletableFuture<>();
    this.pending.add(future);
    return future;
  }

  private void connect() {
    this.machine.handle(new ConnectEvent(new CompletableFuture<>()));
  }

  /*
   **********************************************************
   * The invariants
   **********************************************************
   */

  /**
   * Closes the machine, completes everything it may wait for and checks the invariants that must
   * hold whatever has happened before.
   */
  private void assertCanBeClosed() {
    final CompletableFuture<Void> closeFuture = new CompletableFuture<>();

    this.machine.handle(new ClientCloseEvent(closeFuture));
    for (final CompletableFuture<Void> future : this.pending) {
      future.complete(null);
    }

    Assertions.assertInstanceOf(
        ClosedState.class, this.machine.state(), "The machine must reach the final state");
    Assertions.assertEquals(1, this.finished.size(), "The session must be finished exactly once");
    Assertions.assertNotNull(this.finished.get(0), "The outcome must be set");
    Assertions.assertTrue(closeFuture.isDone(), "The close future must be completed");
    Assertions.assertTrue(this.client.closeCalls() <= 1, "The client must be closed at most once");
    final List<String> calls = this.policy.calls();
    for (int i = 0; i < calls.size(); i++) {
      Assertions.assertEquals(
          i % 2 == 0 ? "start" : "stop", calls.get(i), "The policy calls must alternate: " + calls);
    }
    Assertions.assertEquals(
        0, calls.size() % 2, "Every start must be paired with a stop: " + calls);
  }
}
