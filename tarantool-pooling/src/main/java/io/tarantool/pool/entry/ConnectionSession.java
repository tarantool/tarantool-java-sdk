/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import io.netty.util.Timer;

import io.tarantool.core.IProtoClient;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.availability.AvailabilityPolicy;
import io.tarantool.pool.entry.EntryEvent.ClientCloseEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectEvent;
import io.tarantool.pool.entry.EntryEvent.ReconnectEvent;
import io.tarantool.pool.entry.EntryEvent.RemoteCloseEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.Outcome;

/**
 * A one-shot connection session: connect, run the availability policy, close. It is never reused:
 * create a new session for every reconnect. This is the only public entry point of the package; the
 * machine, its events and states are hidden.
 */
// TODO remove a class when migrating to Java 9+ using Java modules
public final class ConnectionSession {

  private final PoolEntryStateMachine machine;

  public ConnectionSession(
      PoolEntryView view,
      AvailabilityPolicy policy,
      Timer timer,
      long connectTimeout,
      boolean gracefulShutdown,
      ConnectionMetrics metrics,
      Consumer<SessionOutcome> onFinished) {
    Objects.requireNonNull(onFinished, "onFinished must not be null");
    this.machine =
        new PoolEntryStateMachine(
            view,
            policy,
            timer,
            connectTimeout,
            gracefulShutdown,
            metrics,
            o -> onFinished.accept(new SessionOutcome(o)));
  }

  /**
   * Starts the connection process. The returned future is completed when the client is connected
   * (without waiting for the policy) and fails if the session finishes before that. Call it once.
   */
  public CompletableFuture<IProtoClient> connect() {
    final CompletableFuture<IProtoClient> cf = new CompletableFuture<>();
    this.machine.handle(new ConnectEvent(cf));
    return cf;
  }

  /** Closes the session for good. The future completes when the session is finished. */
  public CompletableFuture<Void> close() {
    final CompletableFuture<Void> cf = new CompletableFuture<>();
    this.machine.handle(new ClientCloseEvent(cf));
    return cf;
  }

  /** Asks the session to recycle the connection. The cause may be null. */
  public void reconnect(Throwable cause) {
    this.machine.handle(new ReconnectEvent(cause));
  }

  /** Notifies the session that the connection was closed by the remote side or by a shutdown. */
  public void remoteClosed(Throwable cause) {
    this.machine.handle(new RemoteCloseEvent(cause));
  }

  /** The reason why a session has finished. */
  public static final class SessionOutcome {

    private final Outcome outcome;

    private SessionOutcome(Outcome outcome) {
      this.outcome = outcome;
    }

    /** True if the entry was closed on purpose and must not reconnect. */
    public boolean isClosedByUser() {
      return this.outcome.isClosedByUser();
    }

    /** May be null. */
    public Throwable cause() {
      return this.outcome.cause();
    }
  }
}
