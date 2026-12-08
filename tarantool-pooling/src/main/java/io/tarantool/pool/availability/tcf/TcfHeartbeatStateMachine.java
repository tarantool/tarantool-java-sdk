/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.netty.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.tarantool.core.protocol.IProtoRequestOpts;
import io.tarantool.core.state.AbstractDrainLoopMachine;
import io.tarantool.pool.HeartbeatEvent;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.availability.Metadata;
import io.tarantool.pool.availability.heartbeat.HeartbeatConstants;
import io.tarantool.pool.availability.heartbeat.Utils;
import io.tarantool.pool.availability.heartbeat.exceptions.HeartbeatException;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.KillEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.SendPingEvent;

/**
 * The internal state machine of the default availability policy. It is not a part of the public
 * API: the client must not have access to the machine, its states and its context.
 */
final class TcfHeartbeatStateMachine extends AbstractDrainLoopMachine<TcfHeartbeatEvent> {

  private static final Logger LOGGER = LoggerFactory.getLogger(TcfHeartbeatStateMachine.class);

  private final PoolEntryView view;
  private final Utils utils;
  private final TcfHeartbeatOpts heartbeatOpts;
  private final IProtoRequestOpts heartbeatPingOpts;
  private final String identity;

  private final CompletableFuture<Void> rootCloseFuture = new CompletableFuture<>();
  private final CompletableFuture<Void> rootStartFuture = new CompletableFuture<>();
  private final HeartbeatCtx ctx;
  private volatile TcfHeartbeatState state = new TcfInitialState(this);

  TcfHeartbeatStateMachine(PoolEntryView view, TcfHeartbeatOpts opts, Utils utils) {
    this.view = Objects.requireNonNull(view, "view must not be null");
    this.heartbeatOpts = Objects.requireNonNull(opts, "TcfHeartbeatOpts must not be null!");
    this.utils = Objects.requireNonNull(utils, "Policy is not configured!");
    Objects.requireNonNull(utils.timer(), "Timer must not be null!");

    final Metadata metadata = view.metadata();
    this.identity = metadata.settings().getTag() + '/' + metadata.index();
    this.heartbeatPingOpts =
        IProtoRequestOpts.empty().withRequestTimeout(opts.pingInterval().toMillis());
    this.ctx = new HeartbeatCtx(new ArrayDeque<>(opts.windowSize()));
  }

  @Override
  protected void processEvent(TcfHeartbeatEvent event) {
    this.state.handle(event);
  }

  @Override
  protected void onHandleError(Throwable error) {
    LOGGER.warn(
        "[{}]: caught an unexpected error while handling an event. Stopping the machine and"
            + " reconnecting...",
        this,
        error);
    final boolean isStarted =
        this.rootStartFuture.isDone() && !this.rootStartFuture.isCompletedExceptionally();
    if (isStarted) {
      this.view.changeState(HeartbeatConstants.KILL_STATE);
      handle(KillEvent.INSTANCE);
    } else {
      // The start has failed: do not leave a half-started machine (with a running ping timer)
      // behind. Move to the closed state and release the context.
      this.state = new TcfStoppedState(this);
      this.view.changeState(HeartbeatConstants.INVALIDATE_STATE);
      this.ctx.clear();
      this.rootStartFuture.completeExceptionally(
          new HeartbeatException("Got unexpected errors", error));
    }
  }

  void state(TcfHeartbeatState newState) {
    this.state = newState;
  }

  TcfHeartbeatState state() {
    return this.state;
  }

  HeartbeatCtx ctx() {
    return this.ctx;
  }

  PoolEntryView view() {
    return this.view;
  }

  TcfHeartbeatOpts opts() {
    return this.heartbeatOpts;
  }

  Utils utils() {
    return this.utils;
  }

  CompletableFuture<Void> rootCloseFuture() {
    return this.rootCloseFuture;
  }

  CompletableFuture<Void> rootStartFuture() {
    return this.rootStartFuture;
  }

  IProtoRequestOpts heartbeatPingRequestOpts() {
    return this.heartbeatPingOpts;
  }

  String identity() {
    return this.identity;
  }

  /**
   * The mutable part of the machine state. It is shared between the states and must be accessible
   * for them without any restrictions.
   */
  final class HeartbeatCtx {

    final Deque<Integer> window;
    Timeout heartbeatTask;
    int currentDeathPings;
    int currentFailedPings;
    ClusterStatus clusterStatus;

    /** Monotonic ({@link System#nanoTime()}) timestamp of the last sent ping. */
    long lastPingNanos;

    HeartbeatEvent lastEvent;

    HeartbeatCtx(Deque<Integer> window) {
      this.window = window;
      this.clusterStatus = ClusterStatus.UNKNOWN;
    }

    void clear() {
      cancelNextPingTimer();
      this.window.clear();
      this.heartbeatTask = null;
      this.currentDeathPings = 0;
      this.currentFailedPings = 0;
      this.lastPingNanos = 0;
      this.lastEvent = null;
      this.clusterStatus = ClusterStatus.UNKNOWN;
    }

    void cancelNextPingTimer() {
      if (this.heartbeatTask != null) {
        this.heartbeatTask.cancel();
      }
    }

    void scheduleNextPing(long delta) {
      cancelNextPingTimer();
      this.heartbeatTask =
          utils
              .timer()
              .newTimeout(_u -> handle(SendPingEvent.INSTANCE), delta, TimeUnit.MILLISECONDS);
    }

    void firstSuccess() {
      this.window.clear();
      this.window.addFirst(0);
    }
  }

  enum ClusterStatus {
    UNKNOWN,
    PASSIVE,
    ACTIVE
  }

  @Override
  public String toString() {
    return '[' + this.identity + "][HeartbeatStateMachine]";
  }
}
