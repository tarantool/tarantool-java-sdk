/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import io.tarantool.core.utils.CFUtils;
import io.tarantool.pool.entry.EntryEvent.ClientCloseEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.Outcome;

/** The initial state: nothing has been done yet. */
final class InitState extends EntryState {

  InitState(PoolEntryStateMachine machine) {
    super(machine, "INIT");
  }

  @Override
  protected void onConnect(ConnectEvent event) {
    logStartHandleEvent(event);
    CFUtils.linkFuture(this.machine.rootConnectFuture(), event.connectFuture());
    transitionTo(new ConnectingState(this.machine));
  }

  /** Nothing to release: go straight to the terminal state. */
  @Override
  protected void onClientClose(ClientCloseEvent event) {
    logStartHandleEvent(event);
    this.machine.linkCloseFuture(event);
    ctx().outcome = Outcome.closed();
    transitionTo(new ClosedState(this.machine));
  }

  // conn_closed / reconnect before connect are meaningless: ignore.
  @Override
  protected void onRemoteClose(EntryEvent.RemoteCloseEvent e) {}

  @Override
  protected void onReconnect(EntryEvent.ReconnectEvent e) {}
}
