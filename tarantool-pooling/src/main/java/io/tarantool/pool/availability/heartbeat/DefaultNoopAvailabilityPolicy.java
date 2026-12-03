/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.heartbeat;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import io.micrometer.core.instrument.MeterRegistry;
import io.netty.util.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.tarantool.pool.PoolEntryState;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.availability.AvailabilityPolicy;

/**
 * A policy that never checks the connection: the connection is always available for the load
 * balancer while it is connected. The initial state is {@link HeartbeatConstants#ACTIVE_STATE}, and
 * the same state is set every time the policy is started (after a reconnect).
 */
public class DefaultNoopAvailabilityPolicy implements AvailabilityPolicy {

  private static final Logger LOGGER = LoggerFactory.getLogger(DefaultNoopAvailabilityPolicy.class);

  @Override
  public void configure(Timer timer, MeterRegistry metrics) {
    LOGGER.debug("[Noop policy]: configured with timer: {} and metrics: {}.", timer, metrics);
  }

  @Override
  public PoolEntryState initState(PoolEntryView view) {
    return HeartbeatConstants.ACTIVE_STATE;
  }

  @Override
  public Duration restartBackoff(PoolEntryView view) {
    return Duration.ZERO;
  }

  @Override
  public CompletionStage<Void> start(PoolEntryView view) {
    LOGGER.debug(
        "[{}/{}][Noop policy]: started",
        view.metadata().settings().getTag(),
        view.metadata().index());
    // After a reconnect the connection is hidden from the load balancer by the library, so the
    // policy must make it available again, as required by AvailabilityPolicy#start.
    view.changeState(HeartbeatConstants.ACTIVE_STATE);
    return CompletableFuture.completedFuture(null);
  }

  @Override
  public CompletionStage<Void> stop(PoolEntryView view, Throwable cause) {
    LOGGER.debug(
        "[{}/{}][Noop policy]: stopped",
        view.metadata().settings().getTag(),
        view.metadata().index());
    return CompletableFuture.completedFuture(null);
  }
}
