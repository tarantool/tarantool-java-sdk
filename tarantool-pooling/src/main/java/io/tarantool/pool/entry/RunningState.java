/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import io.tarantool.pool.PoolEntryState;
import io.tarantool.pool.PoolEntryView;

/**
 * The connection is established and the policy is running. The policy drives the availability via
 * {@link PoolEntryView#changeState(PoolEntryState)}; this state only waits for a reason to close.
 * Connection loss, reconnect and close requests are handled by the base class.
 */
final class RunningState extends EntryState {

  RunningState(PoolEntryStateMachine machine) {
    super(machine, "RUNNING");
  }

  @Override
  void enter() {
    this.logger.info(
        "[POOL_ENTRY][{}][{}]: connection is established and availability policy is started",
        this.machine.identity(),
        this);
  }
}
