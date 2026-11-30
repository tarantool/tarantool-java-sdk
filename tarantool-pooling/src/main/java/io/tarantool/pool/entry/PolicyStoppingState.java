/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import io.tarantool.core.utils.CFUtils;
import io.tarantool.pool.entry.EntryEvent.ClientCloseEvent;
import io.tarantool.pool.entry.EntryEvent.PolicyStoppedEvent;
import io.tarantool.pool.entry.EntryEvent.ReconnectEvent;
import io.tarantool.pool.entry.EntryEvent.RemoteCloseEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.ConnectionCtx;
import io.tarantool.pool.entry.PoolEntryStateMachine.Outcome;

/**
 * {@code AvailabilityPolicy.stop} is in flight. The state is entered in two cases:
 *
 * <ul>
 *   <li>the policy start has failed: after the stop the policy is restarted ({@code RESTARTING});
 *   <li>the session is being finished (the connection is lost, a reconnect or a close is
 *       requested): after the stop the client is closed ({@code CLOSING}).
 * </ul>
 *
 * <p>If a reason to finish the session comes while the stop is in flight, the state remembers the
 * outcome and waits for the stop to finish instead of calling {@code stop} twice.
 */
final class PolicyStoppingState extends EntryState {

  PolicyStoppingState(PoolEntryStateMachine machine) {
    super(machine, "POLICY_STOPPING");
  }

  @Override
  void enter() {
    final ConnectionCtx ctx = ctx();
    // The reason of the stop: the session finish or, if there is none, the failed policy start.
    final Throwable cause = ctx.outcome != null ? ctx.outcome.cause() : ctx.policyError;
    this.logger.info(
        "[POOL_ENTRY][{}][{}]: stop the availability policy", this.machine.identity(), this);
    try {
      this.machine
          .policy()
          .stop(this.machine.view(), cause)
          .whenComplete(
              (_u, ex) -> this.machine.handle(new PolicyStoppedEvent(CFUtils.unwrap(ex))));
    } catch (Exception e) {
      this.machine.handle(new PolicyStoppedEvent(e));
    }
  }

  @Override
  protected void onPolicyStopped(PolicyStoppedEvent event) {
    logStartHandleEvent(event);
    if (event.cause() != null) {
      this.logger.warn(
          "[POOL_ENTRY][{}][{}]: policy stop failed: {}",
          this.machine.identity(),
          this,
          event.cause().toString());
    } else {
      this.logger.info(
          "[POOL_ENTRY][{}][{}]: the availability policy is stopped",
          this.machine.identity(),
          this);
    }
    final ConnectionCtx ctx = ctx();
    ctx.policyNeedsStop = false;
    if (ctx.outcome != null) {
      // The session is being finished: only the client is left to close.
      transitionTo(new ClosingState(this.machine));
    } else {
      transitionTo(new PolicyRestartingState(this.machine));
    }
  }

  @Override
  protected void onRemoteClose(RemoteCloseEvent e) {
    logStartHandleEvent(e);
    rememberOutcome(Outcome.failed(e.cause()));
  }

  @Override
  protected void onReconnect(ReconnectEvent e) {
    logStartHandleEvent(e);
    rememberOutcome(Outcome.failed(e.cause()));
  }

  @Override
  protected void onClientClose(ClientCloseEvent e) {
    logStartHandleEvent(e);
    this.machine.linkCloseFuture(e);
    rememberOutcome(Outcome.closed());
  }

  private void rememberOutcome(Outcome outcome) {
    if (ctx().outcome == null) {
      ctx().outcome = outcome;
    }
  }
}
