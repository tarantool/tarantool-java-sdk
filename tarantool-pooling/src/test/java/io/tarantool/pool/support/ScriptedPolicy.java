/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.support;

import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.micrometer.core.instrument.MeterRegistry;
import io.netty.util.Timer;

import io.tarantool.pool.PoolEntryState;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.availability.AvailabilityPolicy;

/**
 * An {@link AvailabilityPolicy} whose answers are scripted by the test.
 *
 * <p>{@code start} and {@code stop} take their answers from the queues in the order of the
 * scripting. When a queue is empty, the call succeeds immediately. The test may make a call fail,
 * throw or hang, or take over the future and complete it at a chosen moment.
 *
 * <p>The policy records the order of the lifecycle calls ({@code start}, {@code stop}), so the test
 * may check that {@code stop} is never called before {@code start} and is called once per start.
 * The policy never changes the state of the view by itself.
 */
public final class ScriptedPolicy implements AvailabilityPolicy {

  /** The state returned by {@link #initState(PoolEntryView)}. */
  public static final PoolEntryState INITIAL_STATE = new PoolEntryState("INITIAL", false) {};

  private final Queue<Supplier<CompletableFuture<Void>>> startOutcomes =
      new ConcurrentLinkedQueue<>();
  private final Queue<Supplier<CompletableFuture<Void>>> stopOutcomes =
      new ConcurrentLinkedQueue<>();
  private final List<String> calls = new CopyOnWriteArrayList<>();
  private final List<Throwable> stopCauses = new CopyOnWriteArrayList<>();
  private final List<PoolEntryView> initViews = new CopyOnWriteArrayList<>();
  private final List<PoolEntryView> startViews = new CopyOnWriteArrayList<>();
  private final AtomicInteger startCalls = new AtomicInteger();
  private final AtomicInteger stopCalls = new AtomicInteger();
  private final AtomicInteger backoffCalls = new AtomicInteger();
  private volatile Supplier<Duration> backoff = () -> Duration.ZERO;
  private volatile PoolEntryState initialState = INITIAL_STATE;
  private volatile Consumer<PoolEntryView> initStateAction = view -> {};

  /** The next {@code start} fails asynchronously with the given cause. */
  public ScriptedPolicy nextStartFails(Throwable cause) {
    this.startOutcomes.add(() -> failed(cause));
    return this;
  }

  /** The next {@code start} throws synchronously. */
  public ScriptedPolicy nextStartThrows(RuntimeException exception) {
    this.startOutcomes.add(
        () -> {
          throw exception;
        });
    return this;
  }

  /** The next {@code start} returns the given future: the test completes it. */
  public ScriptedPolicy nextStartReturns(CompletableFuture<Void> future) {
    this.startOutcomes.add(() -> future);
    return this;
  }

  /** The next {@code stop} fails asynchronously with the given cause. */
  public ScriptedPolicy nextStopFails(Throwable cause) {
    this.stopOutcomes.add(() -> failed(cause));
    return this;
  }

  /** The next {@code stop} throws synchronously. */
  public ScriptedPolicy nextStopThrows(RuntimeException exception) {
    this.stopOutcomes.add(
        () -> {
          throw exception;
        });
    return this;
  }

  /** The next {@code stop} returns the given future: the test completes it. */
  public ScriptedPolicy nextStopReturns(CompletableFuture<Void> future) {
    this.stopOutcomes.add(() -> future);
    return this;
  }

  /** {@code restartBackoff} returns the given duration (may be null). */
  public ScriptedPolicy backoff(Duration duration) {
    this.backoff = () -> duration;
    return this;
  }

  /** {@code restartBackoff} throws the given exception. */
  public ScriptedPolicy backoffThrows(RuntimeException exception) {
    this.backoff =
        () -> {
          throw exception;
        };
    return this;
  }

  /** {@code initState} returns the given state (may be null). */
  public ScriptedPolicy initialState(PoolEntryState state) {
    this.initialState = state;
    return this;
  }

  /** {@code initState} runs the given action with the view before it returns the state. */
  public ScriptedPolicy initStateAction(Consumer<PoolEntryView> action) {
    this.initStateAction = action;
    return this;
  }

  /** The views passed to {@code initState}, in the order of the calls. */
  public List<PoolEntryView> initViews() {
    return this.initViews;
  }

  /** The views passed to {@code start}, in the order of the calls: one per session. */
  public List<PoolEntryView> startViews() {
    return this.startViews;
  }

  /** The recorded lifecycle calls in the order of their occurrence: {@code start}, {@code stop}. */
  public List<String> calls() {
    return this.calls;
  }

  /** The causes passed to {@code stop}, in the order of the calls. May contain nulls. */
  public List<Throwable> stopCauses() {
    return this.stopCauses;
  }

  public int startCalls() {
    return this.startCalls.get();
  }

  public int stopCalls() {
    return this.stopCalls.get();
  }

  public int backoffCalls() {
    return this.backoffCalls.get();
  }

  @Override
  public void configure(Timer timer, MeterRegistry metrics) {}

  @Override
  public PoolEntryState initState(PoolEntryView view) {
    this.initViews.add(view);
    this.initStateAction.accept(view);
    return this.initialState;
  }

  @Override
  public Duration restartBackoff(PoolEntryView view) {
    this.backoffCalls.incrementAndGet();
    return this.backoff.get();
  }

  @Override
  public CompletionStage<Void> start(PoolEntryView view) {
    this.startCalls.incrementAndGet();
    this.calls.add("start");
    this.startViews.add(view);
    return next(this.startOutcomes);
  }

  @Override
  public CompletionStage<Void> stop(PoolEntryView view, Throwable cause) {
    this.stopCalls.incrementAndGet();
    this.calls.add("stop");
    this.stopCauses.add(cause);
    return next(this.stopOutcomes);
  }

  private static CompletableFuture<Void> next(Queue<Supplier<CompletableFuture<Void>>> outcomes) {
    final Supplier<CompletableFuture<Void>> outcome = outcomes.poll();
    return outcome == null ? CompletableFuture.completedFuture(null) : outcome.get();
  }

  private static CompletableFuture<Void> failed(Throwable cause) {
    final CompletableFuture<Void> future = new CompletableFuture<>();
    future.completeExceptionally(cause);
    return future;
  }
}
