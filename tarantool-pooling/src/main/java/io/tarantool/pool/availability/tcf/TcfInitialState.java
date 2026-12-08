/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf;

import io.tarantool.core.utils.CFUtils;
import io.tarantool.pool.availability.heartbeat.HeartbeatConstants;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.StartEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.StopEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatStateMachine.HeartbeatCtx;

final class TcfInitialState extends TcfHeartbeatState {

  TcfInitialState(TcfHeartbeatStateMachine machine) {
    super(machine, "TCF_HB_INIT");
  }

  @Override
  protected void onStart(StartEvent event) {
    logStartHandleEvent(event);
    final TcfHeartbeatOpts opts = machine.opts();
    this.logger.info(
        "[{}][{}]: start TCF heartbeat with [failures = {}, interval = {}, death pings = {}]",
        this.machine.identity(),
        this,
        opts.invalidationThreshold(),
        opts.pingInterval(),
        opts.deathThreshold());

    final HeartbeatCtx ctx = this.machine.ctx();
    ctx.firstSuccess();

    final TcfHeartbeatState nextState = new TcfRunningState(this.machine);
    transitionTo(nextState);
    CFUtils.linkFuture(this.machine.rootStartFuture(), event.startFuture());
    ctx.scheduleNextPing(opts.initialDelay().toMillis());
    this.machine.rootStartFuture().complete(null);
  }

  @Override
  protected void onStop(StopEvent event) {
    logStartHandleEvent(event);
    this.machine.ctx().clear();
    transitionTo(new TcfStoppedState(this.machine));
    this.machine.view().changeState(HeartbeatConstants.INVALIDATE_STATE);
    completeStop(event);
  }
}
