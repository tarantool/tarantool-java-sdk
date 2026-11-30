/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import java.time.Duration;

import io.tarantool.pool.entry.EntryEvent.BackoffElapsedEvent;

/** The policy is stopped and waits for {@code restartBackoff} before the next start. */
final class PolicyRestartingState extends EntryState {

  PolicyRestartingState(PoolEntryStateMachine machine) {
    super(machine, "POLICY_RESTARTING");
  }

  @Override
  void enter() {
    Duration backoff;
    try {
      backoff = this.machine.policy().restartBackoff(this.machine.view());
    } catch (Exception e) {
      this.logger.warn(
          "[{}][{}]: restartBackoff failed, using zero", this.machine.identity(), this, e);
      backoff = null;
    }
    final Duration delay = backoff == null ? Duration.ZERO : backoff;
    this.logger.info("[{}][{}]: restart policy after {}", this.machine.identity(), this, delay);
    ctx().scheduleBackoff(delay);
  }

  @Override
  protected void onBackoffElapsed(BackoffElapsedEvent event) {
    logStartHandleEvent(event);
    ctx().backoffTask = null;
    transitionTo(new PolicyStartingState(this.machine));
  }
}
