/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import io.tarantool.pool.PoolEntryState;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.entry.EntryEvent.ClosedEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.Outcome;

/**
 * Closes the client. The outcome is already known when this state is entered, and the availability
 * policy is already stopped (or has never been started): the policy is stopped by {@link
 * PolicyStoppingState}, which precedes this state.
 *
 * <p>The state hides the connection from the load balancer ({@code CONNECTION_LOST}) and closes the
 * client. Every step is guarded on its own and {@link ClosedEvent} is always sent, even if a step
 * fails: the session must reach {@code CLOSED}, otherwise the pool entry never gets the finish
 * callback and never reconnects.
 *
 * <p>All events except {@link ClosedEvent} are ignored here: the reason of the finish is already
 * fixed.
 */
final class ClosingState extends EntryState {

  private static final String CONNECTION_LOST_NAME = "CONNECTION_LOST_STATE";

  /**
   * The connection is closed or is being closed, so the entry must be hidden from the load
   * balancer. It does not depend on any availability policy.
   */
  private static final PoolEntryState CONNECTION_LOST =
      new PoolEntryState(CONNECTION_LOST_NAME, true) {};

  ClosingState(PoolEntryStateMachine machine) {
    super(machine, "CLOSING");
  }

  @Override
  void enter() {
    final PoolEntryView view = this.machine.view();
    this.logger.info(
        "[{}][{}]: closing the client, reason: {}",
        this.machine.identity(),
        this,
        describeReason(ctx().outcome));

    // The session must reach CLOSED whatever fails here: otherwise the entry never gets the finish
    // callback, so it never reconnects. Every step is guarded on its own.
    // The final state must not depend on the policy: override whatever it has set.
    try {
      view.changeState(CONNECTION_LOST);
    } catch (Exception e) {
      this.logger.warn("[{}][{}]: cannot hide the connection", this.machine.identity(), this, e);
    }
    try {
      view.client().close();
      this.logger.info("[{}][{}]: the client is closed", this.machine.identity(), this);
    } catch (Exception e) {
      this.logger.warn("[{}][{}]: cannot close the client", this.machine.identity(), this, e);
    } finally {
      this.machine.handle(ClosedEvent.INSTANCE);
    }
  }

  private static String describeReason(Outcome outcome) {
    if (outcome.isClosedByUser()) {
      return "closed by user";
    }
    final Throwable cause = outcome.cause();
    return cause != null ? cause.toString() : "reconnect requested";
  }

  @Override
  protected void onClosed(ClosedEvent event) {
    logStartHandleEvent(event);
    transitionTo(new ClosedState(this.machine));
  }

  // The reason is already fixed: only the close future must be linked.
  @Override
  protected void onRemoteClose(EntryEvent.RemoteCloseEvent e) {}

  @Override
  protected void onReconnect(EntryEvent.ReconnectEvent e) {}

  @Override
  protected void onClientClose(EntryEvent.ClientCloseEvent e) {
    logStartHandleEvent(e);
    this.machine.linkCloseFuture(e);
  }
}
