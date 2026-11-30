/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import io.micrometer.core.instrument.LongTaskTimer;

import io.tarantool.core.IProtoClient;
import io.tarantool.core.utils.CFUtils;
import io.tarantool.pool.InstanceConnectionGroup;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.availability.Metadata;
import io.tarantool.pool.entry.EntryEvent.ConnectErrorEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectedEvent;
import io.tarantool.pool.entry.EntryEvent.RemoteCloseEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.Outcome;

/** The client is connecting, authorizing and awaiting the readiness. */
final class ConnectingState extends EntryState {

  ConnectingState(PoolEntryStateMachine machine) {
    super(machine, "CONNECTING");
  }

  @Override
  void enter() {
    final PoolEntryView view = this.machine.view();
    final Metadata meta = view.metadata();
    final InstanceConnectionGroup group = meta.settings();
    final IProtoClient client = view.client();
    final ConnectionMetrics metrics = this.machine.metrics();

    this.logger.info("[{}][{}]: connecting to node", this.machine.identity(), this);
    final LongTaskTimer.Sample timer = metrics.startConnectTimer();
    try {
      client
          .connect(
              group.getAddress(), this.machine.connectTimeout(), this.machine.gracefulShutdown())
          .thenCompose(
              _u ->
                  group.getUser() != null
                      ? client.authorize(group.getUser(), group.getPassword(), group.getAuthType())
                      : client.ping(PoolEntryStateMachine.FIRST_PING_OPTS))
          .thenCompose(_u -> client.awaitConnectionReady())
          .whenComplete(
              (_u, ex) -> {
                metrics.stopConnectTimer(timer);
                this.machine.handle(
                    ex == null
                        ? ConnectedEvent.INSTANCE
                        : new ConnectErrorEvent(CFUtils.unwrap(ex)));
              });
    } catch (Exception e) {
      metrics.stopConnectTimer(timer);
      this.machine.handle(new ConnectErrorEvent(e));
    }
  }

  @Override
  protected void onConnected(ConnectedEvent event) {
    logStartHandleEvent(event);
    this.machine.metrics().connectSucceeded();
    final Metadata meta = this.machine.view().metadata();
    this.logger.info("[POOL_ENTRY][{}][{}]: connected to node", this.machine.identity(), this);
    this.machine.view().emit(l -> l.onConnectionOpened(meta.settings().getTag(), meta.index()));
    // The connect future is completed without waiting for the policy.
    this.machine.rootConnectFuture().complete(this.machine.view().client());
    transitionTo(new PolicyStartingState(this.machine));
  }

  @Override
  protected void onConnectError(ConnectErrorEvent event) {
    logStartHandleEvent(event);
    this.machine.metrics().connectFailed(event.cause());
    this.logger.error(
        "[{}][{}]: connect error: {}", this.machine.identity(), this, event.cause().toString());
    // The onConnectionFailed listener event is emitted by the pool entry for every failed session.
    beginClosing(Outcome.failed(event.cause()));
  }

  /**
   * The channel can be closed after the TCP connect but before the greeting: the client then fires
   * both the close event and fails the connect future. The control event arrives first, so it must
   * be handled as a connect error (metrics, listener); the later {@link ConnectErrorEvent} is
   * ignored by the {@code CLOSING} state.
   */
  @Override
  protected void onRemoteClose(RemoteCloseEvent event) {
    final Throwable cause =
        event.cause() != null
            ? event.cause()
            : new IllegalStateException("Connection is closed while connecting");
    onConnectError(new ConnectErrorEvent(cause));
  }
}
