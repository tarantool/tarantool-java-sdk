/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import io.tarantool.pool.availability.Metadata;
import io.tarantool.pool.entry.EntryEvent.ClientCloseEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectEvent;
import io.tarantool.pool.entry.EntryEvent.ReconnectEvent;
import io.tarantool.pool.entry.EntryEvent.RemoteCloseEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.Outcome;
import io.tarantool.pool.exceptions.PoolClosedException;

/**
 * The terminal state. The machine is never reused: the pool entry creates a new one when it needs
 * to reconnect.
 *
 * <p>On entry the state emits {@code onConnectionClosed}, completes the connect and close futures
 * and calls the finish callback with the outcome of the session. Nothing that fails there may
 * prevent the later steps: the pool entry relies on the callback to reconnect.
 */
final class ClosedState extends EntryState {

  ClosedState(PoolEntryStateMachine machine) {
    super(machine, "CLOSED");
  }

  @Override
  void enter() {
    final Outcome outcome = ctx().outcome;
    // The finish callback and the futures must be reached whatever fails here: the entry relies on
    // the callback to reconnect. The listener notification is guarded on its own.
    try {
      final Metadata meta = this.machine.view().metadata();
      this.machine.view().emit(l -> l.onConnectionClosed(meta.settings().getTag(), meta.index()));
    } catch (Exception e) {
      this.logger.warn(
          "[{}][{}]: cannot notify about the closed connection", this.machine.identity(), this, e);
    }

    // Nobody must wait for a connect that will never happen.
    this.machine
        .rootConnectFuture()
        .completeExceptionally(
            outcome.cause() != null
                ? outcome.cause()
                : new PoolClosedException("Connection is closed: " + this.machine.identity()));
    this.machine.rootCloseFuture().complete(null);
    this.logger.info("[{}][{}]: session is finished", this.machine.identity(), this);
    try {
      this.machine.onFinished().accept(outcome);
    } catch (Exception e) {
      this.logger.error("[{}][{}]: onFinished failed", this.machine.identity(), this, e);
    }
  }

  /** A connect request that raced with a close: nobody must wait for it. */
  @Override
  protected void onConnect(ConnectEvent event) {
    logStartHandleEvent(event);
    event
        .connectFuture()
        .completeExceptionally(
            new PoolClosedException("Connection is closed: " + this.machine.identity()));
  }

  @Override
  protected void onClientClose(ClientCloseEvent event) {
    logStartHandleEvent(event);
    this.machine.linkCloseFuture(event);
  }

  // Everything else is stale.
  @Override
  protected void onRemoteClose(RemoteCloseEvent e) {}

  @Override
  protected void onReconnect(ReconnectEvent e) {}
}
