/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import io.tarantool.core.utils.CFUtils;
import io.tarantool.pool.entry.EntryEvent.PolicyStartErrorEvent;
import io.tarantool.pool.entry.EntryEvent.PolicyStartedEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.ConnectionCtx;

/** {@code AvailabilityPolicy.start} is in flight. */
final class PolicyStartingState extends EntryState {

  PolicyStartingState(PoolEntryStateMachine machine) {
    super(machine, "POLICY_STARTING");
  }

  @Override
  void enter() {
    final ConnectionCtx ctx = ctx();
    ctx.policyNeedsStop = true;
    ctx.policyError = null;
    this.logger.info("[POOL_ENTRY][{}][{}]: start policy", this.machine.identity(), this);
    try {
      this.machine
          .policy()
          .start(this.machine.view())
          .whenComplete(
              (_u, ex) ->
                  this.machine.handle(
                      ex == null
                          ? PolicyStartedEvent.INSTANCE
                          : new PolicyStartErrorEvent(CFUtils.unwrap(ex))));
    } catch (Exception e) {
      this.machine.handle(new PolicyStartErrorEvent(e));
    }
  }

  @Override
  protected void onPolicyStarted(PolicyStartedEvent event) {
    logStartHandleEvent(event);
    transitionTo(new RunningState(this.machine));
  }

  @Override
  protected void onPolicyStartError(PolicyStartErrorEvent event) {
    logStartHandleEvent(event);
    this.logger.warn(
        "[{}][{}]: policy start failed: {}",
        this.machine.identity(),
        this,
        event.cause().toString());
    ctx().policyError = event.cause();
    transitionTo(new PolicyStoppingState(this.machine));
  }
}
