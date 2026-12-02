/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.LongTaskTimer;
import io.micrometer.core.instrument.MeterRegistry;
import io.netty.util.Timeout;
import io.netty.util.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.tarantool.core.IProtoClient;
import io.tarantool.core.IProtoClientImpl;
import io.tarantool.core.WatcherOptions;
import io.tarantool.core.connection.ConnectionCloseEvent;
import io.tarantool.core.connection.ConnectionFactory;
import io.tarantool.core.protocol.Handlers;
import io.tarantool.core.protocol.IProtoResponse;
import io.tarantool.pool.IProtoClientPoolImpl.ConnectionStatistics;
import io.tarantool.pool.availability.AvailabilityPolicy;
import io.tarantool.pool.availability.Metadata;
import io.tarantool.pool.entry.ConnectionMetrics;
import io.tarantool.pool.entry.ConnectionSession;
import io.tarantool.pool.entry.ConnectionSession.SessionOutcome;
import io.tarantool.pool.exceptions.PoolClosedException;

/**
 * Client/connection controller for pool.
 *
 * <p>This class is a long-living supervisor: it owns the {@link IProtoClient}, the current {@link
 * PoolEntryState} and the statistics. Every connection attempt is a one-shot {@link
 * ConnectionSession}, which connects the client and manages the {@link AvailabilityPolicy}
 * lifecycle. When a session finishes with a failure, the entry waits {@code reconnectAfter} and
 * creates a new one. Reconnection is infinite. Every session has its own {@link PoolEntryView}, so
 * a stale task of the policy of a finished session cannot affect the next one.
 *
 * @author <a href="https://github.com/bitgorbovsky">Ivan Bannikov</a>
 */
final class PoolEntry implements AutoCloseable {

  /** Logger instance. */
  private static final Logger LOGGER = LoggerFactory.getLogger(PoolEntry.class);

  /** The time {@link #close()} waits for the current session to finish. */
  private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(30);

  /** Statistics on unavailable and reconnecting connections. Shared by all entries, thread-safe. */
  private final ConnectionStatistics connectionStatistics;

  /** Metrics of {@link PoolEntry}. May be null. */
  private final PoolEntryMetrics metrics;

  /** Instance of netty HashedWheelTimer. Required for reconnecting tasks and for sessions. */
  private final Timer timerService;

  /** Time in milliseconds after that reconnect task will be executed. */
  private final long reconnectAfter;

  /** Connect timeout in milliseconds. Sets by pool, is applied to the next session. */
  private volatile long connectTimeout;

  /** Instance of {@link io.tarantool.core.IProtoClient}. It outlives the sessions. */
  private final IProtoClient client;

  /** Flag for graceful shutdown handling. */
  private final boolean gracefulShutdown;

  /** Optional listener for pool events. */
  private final PoolEventListener poolEventListener;

  /** The group of the entry and the index of the entry within the group. */
  private final Metadata metadata;

  private final String identity;

  /**
   * The availability policy of the entry. It is started for every session and stopped when the
   * session finishes; it controls the availability state of the entry through the session view.
   */
  private final AvailabilityPolicy policy;

  /**
   * The view that was passed to {@link AvailabilityPolicy#initState(PoolEntryView)}. It is handed
   * over to the first session, so the initial view is the view of the first session. Every next
   * session gets its own view. Guarded by {@link #lock}.
   */
  private SessionView initialView;

  /**
   * Guards {@link #isClosed}, {@link #isReconnecting}, {@link #reconnectTask}, {@link #initialView}
   * and the statistics.
   */
  private final Object lock = new Object();

  /**
   * The current availability state. The only source of truth for {@link #isLocked()}. The initial
   * value is set by the policy, then it is changed by the policy and by the sessions.
   */
  private volatile PoolEntryState state;

  /** The current session. The client close events are routed to it. */
  private volatile ConnectionSession session;

  /**
   * The connect future of the current session. It is returned to all outer clients wanting to
   * obtain this client. It is recreated for every session.
   */
  private volatile CompletableFuture<IProtoClient> connectFuture;

  /** Reconnection task. Guarded by {@link #lock}. */
  private Timeout reconnectTask;

  /**
   * True from the first failed session until the next successful connect (or close). It is the
   * source of the {@code reconnecting} statistics. Guarded by {@link #lock}.
   */
  private boolean isReconnecting;

  /** True after {@link #close()}. Guarded by {@link #lock}. */
  private boolean isClosed;

  /**
   * Constructor for PoolEntry.
   *
   * @param factory instance of {@link io.tarantool.core.connection.ConnectionFactory}
   * @param timerService instance of HashedWheelTimer
   * @param metadata the group and the index of the entry within the group
   * @param gracefulShutdown a boolean flag for graceful shutdown
   * @param connectTimeout connection timeout in milliseconds
   * @param reconnectAfter reconnect time in milliseconds
   * @param policy the availability policy of the entry
   * @param watcherOpts options for connection watcher, instance of {@link
   *     io.tarantool.core.WatcherOptions}
   * @param connectionStatistics statistics on unavailable and reconnecting connections. Class is
   *     thread-safe.
   * @param registry instance of {@code io.micrometer.core.instrument.MeterRegistry}
   * @param ignoredPacketsHandler callback for accepting packets which were ignored by IProtoClient
   *     connections.
   * @param useTupleExtension use TUPLE_EXT feature if true.
   */
  public PoolEntry(
      ConnectionFactory factory,
      Timer timerService,
      Metadata metadata,
      boolean gracefulShutdown,
      long connectTimeout,
      long reconnectAfter,
      AvailabilityPolicy policy,
      WatcherOptions watcherOpts,
      ConnectionStatistics connectionStatistics,
      MeterRegistry registry,
      TripleConsumer<String, Integer, IProtoResponse> ignoredPacketsHandler,
      Handlers handlers,
      boolean useTupleExtension,
      PoolEventListener poolEventListener,
      PoolEntryMetrics metrics) {
    this(
        new IProtoClientImpl(
            factory,
            timerService,
            watcherOpts,
            registry,
            Objects.requireNonNull(metadata, "metadata must not be null!")
                .settings()
                .getFlushConsolidationHandler(),
            useTupleExtension),
        timerService,
        metadata,
        gracefulShutdown,
        connectTimeout,
        reconnectAfter,
        policy,
        connectionStatistics,
        registry,
        ignoredPacketsHandler,
        handlers,
        poolEventListener,
        metrics);
  }

  /**
   * Constructor for PoolEntry with a ready client.
   *
   * <p>The entry works with the given client instead of creating its own one. It is intended for
   * tests that need to script the client, so they do not need a network. The client must not be
   * shared with another entry.
   *
   * @param client the client of the entry. The entry registers its listeners and handlers in it and
   *     closes it when the entry is closed
   * @param timerService instance of HashedWheelTimer
   * @param metadata the group and the index of the entry within the group
   * @param gracefulShutdown a boolean flag for graceful shutdown
   * @param connectTimeout connection timeout in milliseconds
   * @param reconnectAfter reconnect time in milliseconds
   * @param policy the availability policy of the entry
   * @param connectionStatistics statistics on unavailable and reconnecting connections. Class is
   *     thread-safe.
   * @param registry instance of {@code io.micrometer.core.instrument.MeterRegistry}, may be null
   * @param ignoredPacketsHandler callback for accepting packets which were ignored by IProtoClient
   *     connections, may be null.
   * @param handlers handlers for the request/response lifecycle events, may be null
   * @param poolEventListener optional listener for pool events
   * @param metrics metrics of the entry, may be null
   */
  PoolEntry(
      IProtoClient client,
      Timer timerService,
      Metadata metadata,
      boolean gracefulShutdown,
      long connectTimeout,
      long reconnectAfter,
      AvailabilityPolicy policy,
      ConnectionStatistics connectionStatistics,
      MeterRegistry registry,
      TripleConsumer<String, Integer, IProtoResponse> ignoredPacketsHandler,
      Handlers handlers,
      PoolEventListener poolEventListener,
      PoolEntryMetrics metrics) {
    this.metadata = Objects.requireNonNull(metadata, "metadata must not be null!");
    this.policy = Objects.requireNonNull(policy, "policy must not be null!");
    this.metrics = metrics;
    this.client = Objects.requireNonNull(client, "client must not be null!");
    this.client.withHandlers(handlers);
    this.connectTimeout = connectTimeout;
    this.gracefulShutdown = gracefulShutdown;
    this.reconnectAfter = reconnectAfter;
    this.timerService = timerService;
    this.connectionStatistics = connectionStatistics;
    this.poolEventListener = poolEventListener;
    // The listeners cannot be removed from the client, so they are registered once and routed to
    // the current session. A stale event can not reach a newer session: the client fires the close
    // event before it allows the next connect.
    this.client.onClose(ConnectionCloseEvent.CLOSE_BY_REMOTE, (c, exc) -> onRemoteClosed(exc));
    this.client.onClose(ConnectionCloseEvent.CLOSE_BY_SHUTDOWN, (c, exc) -> onRemoteClosed(exc));

    if (ignoredPacketsHandler != null) {
      final String tag = this.metadata.settings().getTag();
      final int index = this.metadata.index();
      client.onIgnoredPacket(p -> ignoredPacketsHandler.accept(tag, index, p));
    }

    this.identity = this.metadata.settings().getTag() + '/' + this.metadata.index();
    this.policy.configure(this.timerService, registry);
    final SessionView view = new SessionView();
    // The state does not exist yet: the policy must return it instead of changing it.
    view.forbidMutations();
    try {
      this.state =
          Objects.requireNonNull(this.policy.initState(view), "initial state must not be null!");
    } finally {
      view.allowMutations();
    }
    this.initialView = view;
    if (this.state.isLocked()) {
      this.connectionStatistics.incrementUnavailable();
    }
  }

  /**
   * Getter for {@link io.tarantool.core.IProtoClient} instance.
   *
   * @return instance of {@link io.tarantool.core.IProtoClient}
   */
  public IProtoClient client() {
    return client;
  }

  /**
   * Whether the entry is hidden from the load balancer.
   *
   * @return {@code true} if the current {@link PoolEntryState} is locked.
   */
  public boolean isLocked() {
    return this.state.isLocked();
  }

  /**
   * Setter for {@link #connectTimeout}. It is applied to the next connection attempt.
   *
   * @param timeout connect timeout in milliseconds
   */
  public void setConnectTimeout(long timeout) {
    this.connectTimeout = timeout;
  }

  /**
   * Starts the connection process (once) and returns the future of the current session.
   *
   * <p>The future is completed when the client is connected, without waiting for the availability
   * policy. While the entry waits for a reconnect, the future of the failed session is returned.
   *
   * @return {@link java.util.concurrent.CompletableFuture} with client
   */
  public CompletableFuture<IProtoClient> connect() {
    final CompletableFuture<IProtoClient> result = new CompletableFuture<>();
    final ConnectionSession s;
    synchronized (this.lock) {
      if (this.isClosed) {
        result.completeExceptionally(new PoolClosedException("Pool entry is closed!"));
        return result;
      }
      if (this.connectFuture != null) {
        return this.connectFuture;
      }
      s = createSessionLocked(result);
    }
    runSession(s, result);
    return result;
  }

  /**
   * Closes the session and stops the reconnect task. Waits up to {@link #CLOSE_TIMEOUT} minutes for
   * the session to finish: the policy is stopped and the client is closed. Does not throw, a
   * failure or a timeout is logged. Must not be called from an event loop thread.
   */
  @Override
  public void close() {
    try {
      closeAsync().get(CLOSE_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      LOGGER.warn("Interrupted while closing the pool entry {}", this.identity, e);
    } catch (ExecutionException | TimeoutException e) {
      LOGGER.warn("Cannot close the pool entry {} properly", this.identity, e);
    }
  }

  /**
   * Closes the entry for good: stops the reconnect task and closes the current session (the policy
   * is stopped, then the client is closed). Idempotent.
   *
   * @return the future that is completed when the session is finished
   */
  CompletableFuture<Void> closeAsync() {
    final ConnectionSession s;
    synchronized (this.lock) {
      if (this.isClosed) {
        return CompletableFuture.completedFuture(null);
      }
      this.isClosed = true;
      cancelReconnectLocked();
      // the entry is leaving the pool: it must not be counted as unavailable anymore.
      if (this.state.isLocked()) {
        this.connectionStatistics.decrementUnavailable();
      }
      s = this.session;
    }
    if (s != null) {
      return s.close();
    }
    final String tag = this.metadata.settings().getTag();
    final int index = this.metadata.index();
    emit(listener -> listener.onConnectionClosed(tag, index));
    return CompletableFuture.completedFuture(null);
  }

  /** Must be called under {@link #lock}. The session must be started by {@link #runSession}. */
  private ConnectionSession createSessionLocked(CompletableFuture<IProtoClient> result) {
    final SessionView sessionView = this.initialView != null ? this.initialView : new SessionView();
    this.initialView = null;
    final ConnectionSession s =
        new ConnectionSession(
            sessionView,
            this.policy,
            this.timerService,
            this.connectTimeout,
            this.gracefulShutdown,
            this.metrics,
            outcome -> {
              // The view must be closed before the entry reacts: from now on a stale task of the
              // policy can not change the state, even while the entry waits for the reconnect.
              sessionView.markFinished();
              onSessionFinished(outcome);
            });
    sessionView.bind(s);
    this.session = s;
    this.connectFuture = result;
    return s;
  }

  /** Starts the session outside the lock: the session calls listeners and the policy. */
  private void runSession(ConnectionSession s, CompletableFuture<IProtoClient> result) {
    s.connect()
        .whenComplete(
            (c, ex) -> {
              if (ex == null) {
                synchronized (this.lock) {
                  if (this.isReconnecting) {
                    this.isReconnecting = false;
                    this.connectionStatistics.decrementReconnecting();
                  }
                }
                result.complete(c);
              } else {
                result.completeExceptionally(ex);
              }
            });
  }

  /** The client has been closed by the remote side or by a shutdown. */
  private void onRemoteClosed(Throwable exc) {
    final ConnectionSession s = this.session;
    if (s != null) {
      s.remoteClosed(exc);
    }
  }

  /** Is called by a finished session from its event loop: must not block. */
  private void onSessionFinished(SessionOutcome outcome) {
    if (outcome.isClosedByUser()) {
      return;
    }
    final String tag = this.metadata.settings().getTag();
    final int index = this.metadata.index();
    final Throwable cause = outcome.cause();

    final boolean scheduled;
    synchronized (this.lock) {
      if (this.isClosed) {
        return;
      }
      scheduled = scheduleReconnectLocked();
    }
    if (cause != null) {
      emit(listener -> listener.onConnectionFailed(tag, index, cause));
    }
    if (scheduled) {
      LOGGER.info("reconnect {}/{} after {} ms", tag, index, this.reconnectAfter);
      emit(listener -> listener.onReconnectScheduled(tag, index, this.reconnectAfter));
    }
  }

  /**
   * Schedules the reconnect. The entry is counted as reconnecting only if the reconnect is really
   * scheduled. Must be called under {@link #lock}.
   *
   * @return {@code false} if the timer has refused the task (it is stopped: the pool is closing).
   *     Nothing is going to reconnect the entry then, so it is not counted as reconnecting.
   */
  private boolean scheduleReconnectLocked() {
    try {
      this.reconnectTask =
          this.timerService.newTimeout(
              timeout -> reconnect(), this.reconnectAfter, TimeUnit.MILLISECONDS);
    } catch (Exception e) {
      LOGGER.warn("Cannot schedule the reconnect of {}", this.identity, e);
      if (this.isReconnecting) {
        this.isReconnecting = false;
        this.connectionStatistics.decrementReconnecting();
      }
      return false;
    }
    if (!this.isReconnecting) {
      this.isReconnecting = true;
      this.connectionStatistics.incrementReconnecting();
    }
    return true;
  }

  private void reconnect() {
    final CompletableFuture<IProtoClient> result = new CompletableFuture<>();
    final ConnectionSession s;
    synchronized (this.lock) {
      if (this.isClosed) {
        return;
      }
      this.reconnectTask = null;
      s = createSessionLocked(result);
    }
    runSession(s, result);
  }

  /** Must be called under {@link #lock}. */
  private void cancelReconnectLocked() {
    if (this.reconnectTask != null) {
      this.reconnectTask.cancel();
      this.reconnectTask = null;
    }
    if (this.isReconnecting) {
      this.isReconnecting = false;
      this.connectionStatistics.decrementReconnecting();
    }
  }

  /**
   * Sets a new availability state. Idempotent. The {@code unavailable} statistics are updated when
   * the locked flag changes. After {@link #close()} the statistics are not touched.
   */
  private void changeState(PoolEntryState newState) {
    Objects.requireNonNull(newState, "state must not be null!");
    final PoolEntryState old;
    synchronized (this.lock) {
      old = this.state;
      if (old.equals(newState)) {
        return;
      }
      this.state = newState;
      if (!this.isClosed) {
        if (old.isLocked() && !newState.isLocked()) {
          this.connectionStatistics.decrementUnavailable();
        } else if (!old.isLocked() && newState.isLocked()) {
          this.connectionStatistics.incrementUnavailable();
        }
      }
    }
    LOGGER.debug("[{}]: state {} -> {}", this.identity, old.name(), newState.name());
  }

  /**
   * Calls listener callback if listener present.
   *
   * @param action action to perform
   */
  private void emit(Consumer<PoolEventListener> action) {
    if (poolEventListener != null) {
      try {
        action.accept(poolEventListener);
      } catch (Exception e) {
        LOGGER.error(
            "An unexpected exception was caught while executing an alert in PoolEventListener."
                + " Ignoring...",
            e);
      }
    }
  }

  /**
   * The view of a single session, for the availability policy and for the session itself.
   *
   * <p>The mutating calls ({@code changeState}, {@code reconnect}, {@code emit}) of a view whose
   * session is not the current one anymore are ignored: a stale policy task must not affect a newer
   * session. The calls made before the view is bound to its session are accepted, except for the
   * calls made inside {@link AvailabilityPolicy#initState(PoolEntryView)}: the entry has no state
   * yet, so such calls fail with {@link IllegalStateException}.
   */
  private final class SessionView implements PoolEntryView {

    private volatile ConnectionSession boundSession;

    /** True while the policy computes the initial state. */
    private volatile boolean mutationsForbidden;

    /** True after the session is finished: all the mutating calls are ignored. */
    private volatile boolean finished;

    void markFinished() {
      this.finished = true;
    }

    void bind(ConnectionSession session) {
      this.boundSession = session;
    }

    void forbidMutations() {
      this.mutationsForbidden = true;
    }

    void allowMutations() {
      this.mutationsForbidden = false;
    }

    private void checkMutationsAllowed(String method) {
      if (this.mutationsForbidden) {
        throw new IllegalStateException(
            method
                + " is not allowed in AvailabilityPolicy#initState: return the initial state"
                + " instead.");
      }
    }

    private boolean isStale() {
      if (this.finished) {
        return true;
      }
      final ConnectionSession bound = this.boundSession;
      return bound != null && bound != PoolEntry.this.session;
    }

    @Override
    public void changeState(PoolEntryState state) {
      checkMutationsAllowed("changeState()");
      if (isStale()) {
        LOGGER.debug(
            "[{}]: ignore changeState({}) from a stale view", PoolEntry.this.identity, state);
        return;
      }
      PoolEntry.this.changeState(state);
    }

    @Override
    public Metadata metadata() {
      return PoolEntry.this.metadata;
    }

    @Override
    public PoolEntryState state() {
      return PoolEntry.this.state;
    }

    @Override
    public IProtoClient client() {
      return PoolEntry.this.client;
    }

    @Override
    public void reconnect() {
      checkMutationsAllowed("reconnect()");
      final ConnectionSession s = this.boundSession;
      if (s == null || isStale()) {
        LOGGER.debug(
            "[{}]: ignore reconnect() from a stale or unbound view", PoolEntry.this.identity);
        return;
      }
      s.reconnect(null);
    }

    @Override
    public void emit(Consumer<PoolEventListener> action) {
      checkMutationsAllowed("emit()");
      if (isStale()) {
        return;
      }
      PoolEntry.this.emit(action);
    }
  }

  /** {@link PoolEntry} metrics. */
  static class PoolEntryMetrics implements ConnectionMetrics {

    static final String POOL_CONNECT_SUCCESS_METRIC = "pool.connect.success";
    static final String POOL_CONNECT_SUCCESS_METRIC_DESC = "Total count of succeeded connects";

    /** Count of successful connect attempts. */
    private final Counter poolConnectSuccess;

    static final String POOL_CONNECT_ERRORS_METRIC = "pool.connect.errors";
    static final String POOL_CONNECT_ERRORS_METRIC_DESC = "Total count of connect failures";

    /** Count of failed connect attempts. */
    private final Counter poolConnectErrors;

    static final String POOL_CONNECT_TIME_METRIC = "pool.connect.time";
    static final String POOL_CONNECT_TIME_METRIC_DESC = "Total time of connects";

    /** Time of connect. */
    private final LongTaskTimer poolConnectTime;

    public PoolEntryMetrics(MeterRegistry registry) {

      this.poolConnectSuccess =
          Counter.builder(POOL_CONNECT_SUCCESS_METRIC)
              .description(POOL_CONNECT_SUCCESS_METRIC_DESC)
              .register(registry);

      this.poolConnectErrors =
          Counter.builder(POOL_CONNECT_ERRORS_METRIC)
              .description(POOL_CONNECT_ERRORS_METRIC_DESC)
              .register(registry);

      this.poolConnectTime =
          LongTaskTimer.builder(POOL_CONNECT_TIME_METRIC)
              .description(POOL_CONNECT_TIME_METRIC_DESC)
              .register(registry);
    }

    @Override
    public LongTaskTimer.Sample startConnectTimer() {
      return this.poolConnectTime.start();
    }

    @Override
    public void stopConnectTimer(LongTaskTimer.Sample sample) {
      stopTimer(sample);
    }

    @Override
    public void connectSucceeded() {
      this.poolConnectSuccess.increment();
    }

    @Override
    public void connectFailed(Throwable cause) {
      this.poolConnectErrors.increment();
    }

    /**
     * If timer span is not null, stops time measurement.
     *
     * @param timer an instance of {@code LongTaskTimer.Sample}
     */
    private static void stopTimer(LongTaskTimer.Sample timer) {
      if (timer != null) {
        timer.stop();
      }
    }
  }
}
