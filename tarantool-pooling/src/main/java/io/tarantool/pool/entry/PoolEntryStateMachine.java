/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import io.netty.util.Timeout;
import io.netty.util.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.tarantool.core.IProtoClient;
import io.tarantool.core.protocol.IProtoRequestOpts;
import io.tarantool.core.state.AbstractDrainLoopMachine;
import io.tarantool.core.utils.CFUtils;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.availability.AvailabilityPolicy;
import io.tarantool.pool.availability.Metadata;
import io.tarantool.pool.entry.EntryEvent.BackoffElapsedEvent;
import io.tarantool.pool.entry.EntryEvent.ClientCloseEvent;
import io.tarantool.pool.entry.EntryEvent.ReconnectEvent;

/**
 * The one-shot machine of a single connection session of {@link PoolEntry}: it lives from the first
 * connect attempt until the connection is closed and is never reused. The entry creates a new
 * machine for every reconnect.
 *
 * <p>The machine owns the policy lifecycle ({@code start}/{@code stop}/{@code restartBackoff}) for
 * the session. The reconnect delay and the creation of the next session are the entry's concern.
 */
final class PoolEntryStateMachine extends AbstractDrainLoopMachine<EntryEvent> {

  private static final Logger LOGGER = LoggerFactory.getLogger(PoolEntryStateMachine.class);

  /** IProto options for the first request that checks the connection liveness. */
  static final IProtoRequestOpts FIRST_PING_OPTS =
      IProtoRequestOpts.empty().withRequestTimeout(1000);

  private final PoolEntryView view;
  private final AvailabilityPolicy policy;
  private final Timer timer;
  private final long connectTimeout;
  private final boolean gracefulShutdown;
  private final ConnectionMetrics metrics;
  private final Consumer<Outcome> onFinished;
  private final String identity;

  private final CompletableFuture<IProtoClient> rootConnectFuture = new CompletableFuture<>();
  private final CompletableFuture<Void> rootCloseFuture = new CompletableFuture<>();
  private final ConnectionCtx ctx = new ConnectionCtx();
  private volatile EntryState state = new InitState(this);

  /**
   * @param onFinished is called exactly once, when the machine reaches the terminal state. It is
   *     called from the machine's event loop, so it must not block.
   */
  PoolEntryStateMachine(
      PoolEntryView view,
      AvailabilityPolicy policy,
      Timer timer,
      long connectTimeout,
      boolean gracefulShutdown,
      ConnectionMetrics metrics,
      Consumer<Outcome> onFinished) {
    this.view = Objects.requireNonNull(view, "view must not be null");
    this.policy = Objects.requireNonNull(policy, "policy must not be null");
    this.timer = Objects.requireNonNull(timer, "timer must not be null");
    this.onFinished = Objects.requireNonNull(onFinished, "onFinished must not be null");
    this.connectTimeout = connectTimeout;
    this.gracefulShutdown = gracefulShutdown;
    this.metrics = metrics != null ? metrics : ConnectionMetrics.NOOP;

    final Metadata metadata = view.metadata();
    this.identity = metadata.settings().getTag() + '/' + metadata.index();
  }

  @Override
  protected void processEvent(EntryEvent event) {
    this.state.handle(event);
  }

  @Override
  protected void onHandleError(Throwable error) {
    LOGGER.warn(
        "[{}]: caught an unexpected error while handling an event. Recycling the connection...",
        this,
        error);
    // No-op for the closing/closed states: the first outcome wins.
    handle(new ReconnectEvent(error));
  }

  void linkCloseFuture(ClientCloseEvent event) {
    CFUtils.linkFuture(this.rootCloseFuture, event.closeFuture());
  }

  void state(EntryState newState) {
    this.state = newState;
  }

  EntryState state() {
    return this.state;
  }

  ConnectionCtx ctx() {
    return this.ctx;
  }

  PoolEntryView view() {
    return this.view;
  }

  AvailabilityPolicy policy() {
    return this.policy;
  }

  long connectTimeout() {
    return this.connectTimeout;
  }

  boolean gracefulShutdown() {
    return this.gracefulShutdown;
  }

  ConnectionMetrics metrics() {
    return this.metrics;
  }

  Consumer<Outcome> onFinished() {
    return this.onFinished;
  }

  CompletableFuture<IProtoClient> rootConnectFuture() {
    return this.rootConnectFuture;
  }

  CompletableFuture<Void> rootCloseFuture() {
    return this.rootCloseFuture;
  }

  String identity() {
    return this.identity;
  }

  @Override
  public String toString() {
    return '[' + this.identity + "][PoolEntryStateMachine]";
  }

  /** Reason why the session has finished. */
  static final class Outcome {

    private static final Outcome CLOSED = new Outcome(true, null);

    private final boolean closedByUser;
    private final Throwable cause;

    private Outcome(boolean closedByUser, Throwable cause) {
      this.closedByUser = closedByUser;
      this.cause = cause;
    }

    /** The entry was closed on purpose: the entry must not reconnect. */
    static Outcome closed() {
      return CLOSED;
    }

    /**
     * The connection was lost or recycled: the entry must reconnect after {@code reconnectAfter}.
     */
    static Outcome failed(Throwable cause) {
      return new Outcome(false, CFUtils.unwrap(cause));
    }

    boolean isClosedByUser() {
      return this.closedByUser;
    }

    Throwable cause() {
      return this.cause;
    }
  }

  /**
   * The mutable part of the machine state. It is shared between the states and must be accessible
   * for them without any restrictions.
   */
  final class ConnectionCtx {

    /** True between the {@code policy.start} call and the finished {@code policy.stop}. */
    boolean policyNeedsStop;

    /** The error of the last failed policy start. It is passed to {@code policy.stop}. */
    Throwable policyError;

    /** The reason of the session finish. It is set once, by the first reason. */
    Outcome outcome;

    Timeout backoffTask;

    void scheduleBackoff(Duration delay) {
      cancelBackoff();
      this.backoffTask =
          timer.newTimeout(
              _u -> handle(BackoffElapsedEvent.INSTANCE), delay.toNanos(), TimeUnit.NANOSECONDS);
    }

    void cancelBackoff() {
      if (this.backoffTask != null) {
        this.backoffTask.cancel();
        this.backoffTask = null;
      }
    }
  }
}
