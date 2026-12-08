/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf;

import io.tarantool.pool.availability.heartbeat.exceptions.HeartbeatClosedException;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.StartEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.StopEvent;

final class TcfStoppedState extends TcfHeartbeatState {

  TcfStoppedState(TcfHeartbeatStateMachine machine) {
    super(machine, "TCF_HB_STOPPED");
  }

  @Override
  protected void onStart(StartEvent event) {
    logStartHandleEvent(event);
    event.startFuture().completeExceptionally(new HeartbeatClosedException("Already closed!"));
  }

  @Override
  protected void onStop(StopEvent event) {
    logStartHandleEvent(event);
    completeStop(event);
  }
}
