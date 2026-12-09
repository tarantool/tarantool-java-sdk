/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.LongTaskTimer;

import io.tarantool.core.connection.exceptions.ConnectionException;
import io.tarantool.core.exceptions.BoxError;
import io.tarantool.core.exceptions.ShutdownException;
import io.tarantool.core.protocol.IProtoResponse;
import io.tarantool.core.protocol.requests.IProtoConstant;
import io.tarantool.core.utils.CFUtils;
import io.tarantool.pool.HeartbeatEvent;
import io.tarantool.pool.PoolEntryState;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.availability.Metadata;
import io.tarantool.pool.availability.heartbeat.HeartbeatConstants;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.ActivateEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.InvalidateEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.KillEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.PassiveClusterEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.PongEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.SendPingEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.StartEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.StopEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatStateMachine.ClusterStatus;
import io.tarantool.pool.availability.tcf.TcfHeartbeatStateMachine.HeartbeatCtx;

final class TcfRunningState extends TcfHeartbeatState {

  /**
   * Error code that TCF returns for a DML user on a node of the passive cluster ("DML is blocked,
   * cluster is passive"). It is a custom code of the TCF {@code worker} role, not a Tarantool one.
   */
  private static final int TCF_DML_BLOCKED_ERROR_CODE = 511;

  /**
   * Error code that a node returns when the user is not allowed to call {@code tcf_is_active}. A
   * node of the passive cluster may answer with it as well, see {@link
   * IProtoConstant#IPROTO_ERR_ACCESS_DENIED}.
   */
  private static final int ACCESS_DENIED_ERROR_CODE = IProtoConstant.IPROTO_ERR_ACCESS_DENIED;

  TcfRunningState(TcfHeartbeatStateMachine machine) {
    super(machine, "TCF_HB_RUNNING");
  }

  @Override
  protected void onStart(StartEvent event) {
    logStartHandleEvent(event);
    CFUtils.linkFuture(this.machine.rootStartFuture(), event.startFuture());
  }

  @Override
  protected void onStop(StopEvent event) {
    logStartHandleEvent(event);
    transitionTo(new TcfStoppedState(this.machine));
    this.machine.view().changeState(HeartbeatConstants.INVALIDATE_STATE);
    this.machine.ctx().clear();
    completeStop(event);
    this.logger.info("[{}][{}]: availability policy is stopped", machine.identity(), this);
  }

  @Override
  protected void onActivate(ActivateEvent event) {
    emitStateChange(
        event, HeartbeatConstants.ACTIVE_STATE, HeartbeatEvent.ACTIVATE, "connection is OK");
  }

  @Override
  protected void onInvalidate(InvalidateEvent event) {
    emitStateChange(
        event,
        HeartbeatConstants.INVALIDATE_STATE,
        HeartbeatEvent.INVALIDATE,
        "connection is invalid");
  }

  @Override
  protected void onKill(KillEvent event) {
    transitionTo(new TcfStoppedState(this.machine));
    this.machine.ctx().clear();
    emitStateChange(event, HeartbeatConstants.KILL_STATE, HeartbeatEvent.KILL, null);
    this.logger.warn("[{}][{}]: close connection", this.machine.identity(), this);
    this.machine.view().reconnect();
  }

  @Override
  protected void onPassiveCluster(PassiveClusterEvent event) {
    emitStateChange(event, HeartbeatConstants.INVALIDATE_STATE, HeartbeatEvent.INVALIDATE, null);
  }

  @Override
  protected void onSendPing(SendPingEvent event) {
    logStartHandleEvent(event);
    this.machine.ctx().lastPingNanos = System.nanoTime();
    final LongTaskTimer.Sample timer = this.machine.utils().beginHeartbeatTimeMetric();

    CompletableFuture<IProtoResponse> ping;
    try {
      ping =
          Objects.requireNonNull(
              this.machine
                  .opts()
                  .activeFunction()
                  .apply(this.machine.view().client(), this.machine.heartbeatPingRequestOpts()),
              "ping function returned null");
    } catch (Exception e) {
      this.logger.debug(
          "[{}][{}]: caught an error while sending the ping...", this.machine.identity(), this, e);
      ping = new CompletableFuture<>();
      ping.completeExceptionally(e);
    }

    ping.whenComplete(
        (res, ex) -> {
          this.machine.utils().finishHeartbeatTimeMetric(timer);
          this.machine.handle(new PongEvent(res, ex));
        });
  }

  @Override
  protected void onPong(PongEvent event) {
    logStartHandleEvent(event);

    final Throwable error = CFUtils.unwrap(event.exception());
    if (isTerminalError(error)) {
      this.logger.warn(
          "[{}][{}]: connection is dead: {}", this.machine.identity(), this, error.toString());
      this.machine.handle(KillEvent.INSTANCE);
      return;
    }

    nextPing();

    final boolean isPassive = isPassiveCluster(event);
    final boolean isActive =
        !isPassive
            && error == null
            && PingResult.hasActivePing(event.response(), this.machine.identity());

    if (isActive || isPassive) {
      handleHealthyPing(isActive);
    } else {
      handleFailedPing(event, error);
    }
  }

  private void handleHealthyPing(boolean isActive) {
    this.machine.utils().incHeartbeatCounters(0);
    recordPingToWindow(0);
    this.machine.ctx().currentDeathPings = 0;

    if (isActive) {
      updateClusterRole(ClusterStatus.ACTIVE);
      final HeartbeatCtx ctx = this.machine.ctx();
      final TcfHeartbeatOpts opts = this.machine.opts();
      if (opts.invalidationThreshold() > ctx.currentFailedPings) {
        compareWithLastAndSend(HeartbeatEvent.ACTIVATE, ActivateEvent.INSTANCE);
      }
    } else {
      updateClusterRole(ClusterStatus.PASSIVE);
      compareWithLastAndSend(HeartbeatEvent.INVALIDATE, PassiveClusterEvent.INSTANCE);
    }
  }

  private void handleFailedPing(PongEvent event, Throwable error) {
    if (error != null) {
      this.logger.debug(
          "[{}][{}]: ping failed: {}", this.machine.identity(), this, event.exception().toString());
    }

    this.machine.utils().incHeartbeatCounters(1);
    recordPingToWindow(1);

    final HeartbeatCtx ctx = this.machine.ctx();
    final TcfHeartbeatOpts opts = this.machine.opts();

    if (opts.windowSize() > ctx.window.size()) {
      return;
    }

    if (ctx.currentFailedPings >= opts.invalidationThreshold()) {
      compareWithLastAndSend(HeartbeatEvent.INVALIDATE, InvalidateEvent.INSTANCE);
      if (++ctx.currentDeathPings > opts.deathThreshold()) {
        compareWithLastAndSend(HeartbeatEvent.KILL, KillEvent.INSTANCE);
      }
    }
  }

  private void recordPingToWindow(int failure) {
    final HeartbeatCtx ctx = this.machine.ctx();
    final int maxWindowSize = this.machine.opts().windowSize();

    ctx.window.addFirst(failure);
    ctx.currentFailedPings += failure;
    if (ctx.window.size() > maxWindowSize) {
      ctx.currentFailedPings -= ctx.window.removeLast();
    }
  }

  private void updateClusterRole(ClusterStatus targetClusterStatus) {
    final HeartbeatCtx ctx = this.machine.ctx();
    if (ctx.clusterStatus != targetClusterStatus) {
      logger.warn(
          "[{}][{}]: Connection now belongs to a {} cluster (from {}).",
          this.machine.identity(),
          this,
          targetClusterStatus,
          ctx.clusterStatus);
      ctx.clusterStatus = targetClusterStatus;
    }
  }

  private boolean isPassiveCluster(PongEvent event) {
    if (event.exception() != null) {
      return isDmlBlocked(CFUtils.unwrap(event.exception()));
    } else {
      return PingResult.hasPassivePing(event.response(), this.machine.identity());
    }
  }

  private void emitStateChange(
      TcfHeartbeatEvent event, PoolEntryState viewState, HeartbeatEvent hbEvent, String infoMsg) {
    logStartHandleEvent(event);
    final PoolEntryView view = this.machine.view();
    final Metadata meta = view.metadata();
    view.changeState(viewState);
    this.machine.ctx().lastEvent = hbEvent;
    view.emit(l -> l.onHeartbeatEvent(meta.settings().getTag(), meta.index(), hbEvent));
    if (infoMsg != null) {
      this.logger.info("[{}][{}]: {}", this.machine.identity(), this, infoMsg);
    }
  }

  private void nextPing() {
    final long elapsed =
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - machine.ctx().lastPingNanos);
    final long delta = machine.opts().pingInterval().toMillis() - elapsed;
    if (delta <= 0) {
      machine.handle(SendPingEvent.INSTANCE);
    } else {
      machine.ctx().scheduleNextPing(delta);
    }
  }

  private void compareWithLastAndSend(HeartbeatEvent expectedLast, TcfHeartbeatEvent eventToSend) {
    if (machine.ctx().lastEvent != expectedLast) {
      machine.handle(eventToSend);
    }
  }

  // TODO decide which exceptions are terminal
  private static boolean isTerminalError(Throwable error) {
    return error instanceof ConnectionException
        || error instanceof ShutdownException
        || error instanceof IllegalStateException
        || error instanceof NullPointerException;
  }

  /** Whether the node answered the authentication with the "DML is blocked" error of TCF. */
  private static boolean isDmlBlocked(Throwable cause) {
    final boolean isBoxError = cause instanceof BoxError;
    if (isBoxError) {
      final BoxError boxError = (BoxError) cause;
      final int code = boxError.errorCode();
      return code == TCF_DML_BLOCKED_ERROR_CODE || code == ACCESS_DENIED_ERROR_CODE;
    }
    return false;
  }
}
