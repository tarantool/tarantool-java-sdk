/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.MeterRegistry;
import io.netty.util.Timer;

import io.tarantool.pool.PoolEntryState;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.availability.AvailabilityPolicy;
import io.tarantool.pool.availability.heartbeat.HeartbeatConstants;
import io.tarantool.pool.availability.heartbeat.Utils;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.StartEvent;
import io.tarantool.pool.availability.tcf.TcfHeartbeatEvent.StopEvent;

public class TcfAvailabilityPolicy implements AvailabilityPolicy {

  private final AtomicReference<Utils> utils;

  private final TcfHeartbeatOpts opts;

  private final Map<PoolEntryView, TcfHeartbeatStateMachine> entries;

  private final Set<InetSocketAddress> activeTags = new HashSet<>();

  public TcfAvailabilityPolicy(TcfHeartbeatOpts opts, Set<InetSocketAddress> active) {
    this.opts = Objects.requireNonNull(opts, "TcfHeartbeatOpts options must not be null!");
    Objects.requireNonNull(activeTags);
    this.utils = new AtomicReference<>(null);
    this.entries = new ConcurrentHashMap<>();
    this.activeTags.addAll(active);
  }

  @Override
  public PoolEntryState initState(PoolEntryView view) {
    return this.activeTags.contains(view.metadata().settings().getAddress())
        ? HeartbeatConstants.ACTIVE_STATE
        : HeartbeatConstants.INVALIDATE_STATE;
  }

  @Override
  public Duration restartBackoff(PoolEntryView view) {
    return Duration.ZERO;
  }

  @Override
  public CompletionStage<Void> start(PoolEntryView view) {
    Objects.requireNonNull(view);
    final CompletableFuture<Void> cf = new CompletableFuture<>();

    try {
      final TcfHeartbeatStateMachine m =
          this.entries.computeIfAbsent(
              view, old -> new TcfHeartbeatStateMachine(view, this.opts, this.utils.get()));
      m.handle(new StartEvent(cf));
    } catch (Exception ex) {
      cf.completeExceptionally(ex);
    }
    return cf;
  }

  @Override
  public CompletionStage<Void> stop(PoolEntryView view, Throwable cause) {
    Objects.requireNonNull(view);
    final CompletableFuture<Void> cf = new CompletableFuture<>();

    final TcfHeartbeatStateMachine machine = this.entries.remove(view);
    if (machine == null) {
      cf.complete(null);
      return cf;
    }

    machine.handle(new StopEvent(cf, cause));
    return cf;
  }

  @Override
  public void configure(Timer timer, MeterRegistry metrics) {
    Objects.requireNonNull(timer, "timer must not be null");
    this.utils.compareAndSet(null, Utils.configure(timer, metrics));
  }
}
