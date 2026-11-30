/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import java.util.concurrent.CompletableFuture;

import io.tarantool.core.IProtoClient;
import io.tarantool.core.state.Event;

/**
 * Events of the one-shot {@link PoolEntryStateMachine}.
 *
 * <p>The events are split into two groups:
 *
 * <ul>
 *   <li><b>regular events</b> are produced by the machine itself or by the results of the
 *       asynchronous operations it has started (connect, {@code policy.start}, {@code policy.stop},
 *       timers). They are handled in the order of arrival;
 *   <li><b>control events</b> ({@link RemoteCloseEvent}, {@link ReconnectEvent}, {@link
 *       ClientCloseEvent}) describe an <i>external</i> reason to finish the session. They have the
 *       highest priority: the machine handles them before any regular event that is already queued.
 * </ul>
 *
 * <p>A state handles only the events that make sense for it. Every other event is ignored, and this
 * is how stale events (for example, a result of {@code policy.start} that arrives after the session
 * has started closing) are dropped.
 */
abstract class EntryEvent implements Event {

  private final String name;

  EntryEvent(String name) {
    this.name = name;
  }

  @Override
  public String toString() {
    return this.name;
  }

  /**
   * A command to start the connection process. It is the first event of every session.
   *
   * <p><b>Sent by:</b> {@code ConnectionSession.connect()}, that is, by the pool entry when it
   * creates a session (the first connect or a reconnect).
   *
   * <p><b>Handled by:</b>
   *
   * <ul>
   *   <li>{@code InitState}: links {@link #connectFuture()} with the root connect future of the
   *       machine and moves to {@code CONNECTING};
   *   <li>{@code ClosedState}: fails {@link #connectFuture()} with {@code PoolClosedException}.
   *       This is the case when a close request has overtaken this event (control events are
   *       handled first), so nobody is left waiting for a connect that will never happen;
   *   <li>any other state ignores it.
   * </ul>
   *
   * <p>The future carried by the event is completed with the client when the connection is
   * established (see {@link ConnectedEvent}) and fails if the session finishes before that.
   */
  static final class ConnectEvent extends EntryEvent {

    private final CompletableFuture<IProtoClient> connectFuture;

    ConnectEvent(CompletableFuture<IProtoClient> connectFuture) {
      super("CONNECT_EVT");
      this.connectFuture = connectFuture;
    }

    /**
     * The future that the owner of the session waits for.
     *
     * @return never null.
     */
    CompletableFuture<IProtoClient> connectFuture() {
      return this.connectFuture;
    }
  }

  /**
   * The network connection is established: the TCP connect is done, the greeting is received, the
   * authorization (or the first ping when there is no user) has succeeded and the connection is
   * ready for requests.
   *
   * <p><b>Sent by:</b> the connect chain that {@code ConnectingState} starts when it is entered.
   *
   * <p><b>Handled by:</b> {@code ConnectingState}: increments the success metric, emits {@code
   * onConnectionOpened}, completes the connect future (without waiting for the availability policy)
   * and moves to {@code POLICY_STARTING}. Other states ignore it: for example, if a close request
   * has already moved the session to {@code CLOSING}, a late {@code ConnectedEvent} is dropped.
   *
   * <p>It has no payload, so a single shared instance is used.
   */
  static final class ConnectedEvent extends EntryEvent {

    static final EntryEvent INSTANCE = new ConnectedEvent();

    private ConnectedEvent() {
      super("CONNECTED_EVT");
    }
  }

  /**
   * The connection process has failed: the connect itself, the authorization or the first ping.
   *
   * <p><b>Sent by:</b> the connect chain of {@code ConnectingState} (also when the chain could not
   * be started because of a synchronous exception). {@code ConnectingState} also creates it from a
   * {@link RemoteCloseEvent} that arrives while connecting, because the client reports a close both
   * through the close listener and through the failed connect future.
   *
   * <p><b>Handled by:</b> {@code ConnectingState}: increments the error metric, logs the error and
   * starts closing the session with a <i>failed</i> outcome, so the pool entry will reconnect.
   * Other states ignore it.
   */
  static final class ConnectErrorEvent extends EntryEvent {

    private final Throwable cause;

    ConnectErrorEvent(Throwable cause) {
      super("CONNECT_ERROR_EVT");
      this.cause = cause;
    }

    /**
     * The reason of the failure.
     *
     * @return never null.
     */
    Throwable cause() {
      return this.cause;
    }
  }

  /**
   * {@code AvailabilityPolicy.start} has completed successfully: the policy is running and is now
   * responsible for the availability state of the entry.
   *
   * <p><b>Sent by:</b> {@code PolicyStartingState}, when the stage returned by the policy completes
   * normally.
   *
   * <p><b>Handled by:</b> {@code PolicyStartingState}: moves to {@code RUNNING}. Other states
   * ignore it. This is also the case when a close request has arrived while the policy was
   * starting.
   *
   * <p>It has no payload, so a single shared instance is used.
   */
  static final class PolicyStartedEvent extends EntryEvent {

    static final EntryEvent INSTANCE = new PolicyStartedEvent();

    private PolicyStartedEvent() {
      super("POLICY_STARTED_EVT");
    }
  }

  /**
   * {@code AvailabilityPolicy.start} has failed: the returned stage completed exceptionally or the
   * call itself threw an exception.
   *
   * <p><b>Sent by:</b> {@code PolicyStartingState}.
   *
   * <p><b>Handled by:</b> {@code PolicyStartingState}: remembers {@link #cause()} (it is passed to
   * {@code policy.stop}) and moves to {@code POLICY_STOPPING}. Per the policy contract the library
   * then stops and restarts the policy while the connection stays up. Other states ignore it.
   */
  static final class PolicyStartErrorEvent extends EntryEvent {

    private final Throwable cause;

    PolicyStartErrorEvent(Throwable cause) {
      super("POLICY_START_ERROR_EVT");
      this.cause = cause;
    }

    /**
     * The reason why the policy has not started.
     *
     * @return never null.
     */
    Throwable cause() {
      return this.cause;
    }
  }

  /**
   * {@code AvailabilityPolicy.stop} has finished in {@code POLICY_STOPPING}. The state is entered
   * after a failed policy start and when the session is being finished, so this is the only place
   * where the policy is stopped.
   *
   * <p><b>Sent by:</b> {@code PolicyStoppingState}, when the stage returned by the policy completes
   * (normally or not) or when the call throws.
   *
   * <p><b>Handled by:</b> {@code PolicyStoppingState}. The result of the stop does not change the
   * flow, a failed stop is only logged:
   *
   * <ul>
   *   <li>if the session is being finished (the reason is known), moves to {@code CLOSING}, where
   *       only the client is left to close;
   *   <li>otherwise (the policy start has failed) moves to {@code POLICY_RESTARTING}.
   * </ul>
   */
  static final class PolicyStoppedEvent extends EntryEvent {

    private final Throwable cause;

    PolicyStoppedEvent(Throwable cause) {
      super("POLICY_STOPPED_EVT");
      this.cause = cause;
    }

    /**
     * The reason why the stop has failed.
     *
     * @return null if the stop has completed successfully.
     */
    Throwable cause() {
      return this.cause;
    }
  }

  /**
   * The {@code restartBackoff} delay of the policy has elapsed, so the policy can be started again.
   *
   * <p><b>Sent by:</b> the timer that {@code PolicyRestartingState} sets when it is entered. The
   * delay is {@code AvailabilityPolicy.restartBackoff(view)}. The timer is cancelled if the session
   * starts closing in the meantime.
   *
   * <p><b>Handled by:</b> {@code PolicyRestartingState}: moves to {@code POLICY_STARTING}. Other
   * states ignore it, which also covers an event that has been queued just before the timer was
   * cancelled.
   *
   * <p>It has no payload, so a single shared instance is used.
   */
  static final class BackoffElapsedEvent extends EntryEvent {

    static final EntryEvent INSTANCE = new BackoffElapsedEvent();

    private BackoffElapsedEvent() {
      super("BACKOFF_ELAPSED_EVT");
    }
  }

  /**
   * The session has been closed: the client has been closed. The availability policy has been
   * stopped before (see {@link PolicyStoppedEvent}) if it had been started.
   *
   * <p>Do not confuse it with the requests to close: {@link RemoteCloseEvent} reports that the
   * connection was closed by <i>somebody else</i>, {@link ClientCloseEvent} is a request of the
   * pool entry owner. Those start the closing, this one reports that the session has
   * <i>finished</i> closing.
   *
   * <p><b>Sent by:</b> {@code ClosingState}, after the attempt to close the client. It is sent even
   * if hiding the connection or closing the client has failed (the failure is logged), so the
   * session always reaches {@code CLOSED}.
   *
   * <p><b>Handled by:</b> {@code ClosingState}: moves to the terminal {@code CLOSED} state, which
   * emits {@code onConnectionClosed} (a failure of the listener is logged and ignored), completes
   * the futures and notifies the owner about the outcome. Other states ignore it.
   *
   * <p>It has no payload, so a single shared instance is used.
   */
  static final class ClosedEvent extends EntryEvent {

    static final EntryEvent INSTANCE = new ClosedEvent();

    private ClosedEvent() {
      super("CLOSED_EVT");
    }
  }

  /**
   * <b>Control event.</b> The connection has been closed from outside: by the remote side or by a
   * graceful shutdown of the server ({@code CLOSE_BY_REMOTE} and {@code CLOSE_BY_SHUTDOWN} of the
   * client). A close made by the session itself (see {@link ClosedEvent}) is not reported with this
   * event.
   *
   * <p><b>Sent by:</b> the pool entry, from the close listener of the client, through {@code
   * ConnectionSession.remoteClosed(Throwable)}.
   *
   * <p><b>Handled by:</b>
   *
   * <ul>
   *   <li>by default (all states with a live connection): starts closing the session with a
   *       <i>failed</i> outcome, so the pool entry will reconnect;
   *   <li>{@code ConnectingState}: treats it as a connect error (metrics, log) because the client
   *       reports an early close both with this event and with a failed connect future;
   *   <li>{@code PolicyStoppingState}: only remembers the outcome and waits until the policy stop
   *       finishes;
   *   <li>{@code InitState}, {@code ClosingState}, {@code ClosedState}: ignore it, because there is
   *       nothing to close or the reason of the finish is already fixed.
   * </ul>
   */
  static final class RemoteCloseEvent extends Control {

    private final Throwable cause;

    RemoteCloseEvent(Throwable cause) {
      super("REMOTE_CLOSE_EVT");
      this.cause = cause;
    }

    /**
     * The reason reported by the client.
     *
     * @return may be null.
     */
    Throwable cause() {
      return this.cause;
    }
  }

  /**
   * <b>Control event.</b> A request to recycle the connection: close the current session and let
   * the pool entry create a new one after {@code reconnectAfter}.
   *
   * <p><b>Sent by:</b>
   *
   * <ul>
   *   <li>{@link io.tarantool.pool.PoolEntryView#reconnect()}, that is, by the availability policy
   *       (for example, the default policy does it when the connection is considered dead). The
   *       cause is null in this case;
   *   <li>the machine itself, when an unexpected exception is thrown while an event is handled. The
   *       cause is that exception.
   * </ul>
   *
   * <p><b>Handled by:</b> the same way as {@link RemoteCloseEvent}: a <i>failed</i> outcome and the
   * closing of the session. {@code InitState}, {@code ClosingState} and {@code ClosedState} ignore
   * it.
   */
  static final class ReconnectEvent extends Control {

    private final Throwable cause;

    ReconnectEvent(Throwable cause) {
      super("RECONNECT_EVT");
      this.cause = cause;
    }

    /**
     * The reason of the reconnect.
     *
     * @return may be null.
     */
    Throwable cause() {
      return this.cause;
    }
  }

  /**
   * <b>Control event.</b> A request to close the session for good: the pool entry is closed and
   * must not reconnect. "Client" here is the owner of the pool entry, not {@code IProtoClient}.
   *
   * <p><b>Sent by:</b> the pool entry when it is closed, through {@code ConnectionSession.close()}.
   *
   * <p><b>Handled by:</b>
   *
   * <ul>
   *   <li>{@code InitState}: nothing has been started, so the machine goes straight to {@code
   *       CLOSED};
   *   <li>all states with a live connection: starts closing the session with a <i>closed</i>
   *       outcome (the owner does not reconnect). In {@code PolicyStoppingState} the outcome is
   *       only remembered until the policy stop finishes;
   *   <li>{@code ClosingState} and {@code ClosedState}: only link {@link #closeFuture()}, the
   *       session is already finishing.
   * </ul>
   *
   * <p>In every case {@link #closeFuture()} is completed when the session has finished.
   */
  static final class ClientCloseEvent extends Control {

    private final CompletableFuture<Void> closeFuture;

    ClientCloseEvent(CompletableFuture<Void> closeFuture) {
      super("CLIENT_CLOSE_EVT");
      this.closeFuture = closeFuture;
    }

    /**
     * The future that the caller waits for.
     *
     * @return never null.
     */
    CompletableFuture<Void> closeFuture() {
      return this.closeFuture;
    }
  }

  /**
   * A marker class. All event classes extending this class act as control signals and have the
   * highest priority over regular events.
   */
  private abstract static class Control extends EntryEvent {

    Control(String name) {
      super(name);
    }

    @Override
    public final boolean isControl() {
      return true;
    }
  }
}
