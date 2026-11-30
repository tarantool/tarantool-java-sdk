/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.tarantool.core.state.State;
import io.tarantool.pool.entry.EntryEvent.BackoffElapsedEvent;
import io.tarantool.pool.entry.EntryEvent.ClientCloseEvent;
import io.tarantool.pool.entry.EntryEvent.ClosedEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectErrorEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectEvent;
import io.tarantool.pool.entry.EntryEvent.ConnectedEvent;
import io.tarantool.pool.entry.EntryEvent.PolicyStartErrorEvent;
import io.tarantool.pool.entry.EntryEvent.PolicyStartedEvent;
import io.tarantool.pool.entry.EntryEvent.PolicyStoppedEvent;
import io.tarantool.pool.entry.EntryEvent.ReconnectEvent;
import io.tarantool.pool.entry.EntryEvent.RemoteCloseEvent;
import io.tarantool.pool.entry.PoolEntryStateMachine.ConnectionCtx;
import io.tarantool.pool.entry.PoolEntryStateMachine.Outcome;

/**
 * The base class of the states of the one-shot connection machine. Events that are not meaningful
 * for a state are ignored by default (this is how stale events are dropped).
 */
abstract class EntryState implements State<EntryEvent> {

  protected final Logger logger = LoggerFactory.getLogger(getClass());

  protected final PoolEntryStateMachine machine;
  private final String name;

  EntryState(PoolEntryStateMachine machine, String name) {
    this.machine = machine;
    this.name = name;
  }

  @Override
  public void handle(EntryEvent event) {
    if (event == null) {
      this.logger.debug("[{}][{}]: got a null event. Skipping...", machine.identity(), this);
      return;
    }
    this.logger.debug("[{}][{}]: received '{}' event", machine.identity(), this, event);

    if (event instanceof ConnectEvent) onConnect((ConnectEvent) event);
    else if (event instanceof ConnectedEvent) onConnected((ConnectedEvent) event);
    else if (event instanceof ConnectErrorEvent) onConnectError((ConnectErrorEvent) event);
    else if (event instanceof PolicyStartedEvent) onPolicyStarted((PolicyStartedEvent) event);
    else if (event instanceof PolicyStartErrorEvent)
      onPolicyStartError((PolicyStartErrorEvent) event);
    else if (event instanceof PolicyStoppedEvent) onPolicyStopped((PolicyStoppedEvent) event);
    else if (event instanceof BackoffElapsedEvent) onBackoffElapsed((BackoffElapsedEvent) event);
    else if (event instanceof ClosedEvent) onClosed((ClosedEvent) event);
    else if (event instanceof RemoteCloseEvent) onRemoteClose((RemoteCloseEvent) event);
    else if (event instanceof ReconnectEvent) onReconnect((ReconnectEvent) event);
    else if (event instanceof ClientCloseEvent) onClientClose((ClientCloseEvent) event);
    else
      this.logger.debug(
          "[{}][{}]: received an unexpected '{}' event", machine.identity(), this, event);
  }

  /** Entry action. It is invoked by {@link #transitionTo(EntryState)}. */
  void enter() {}

  protected void onConnect(ConnectEvent e) {}

  protected void onConnected(ConnectedEvent e) {}

  protected void onConnectError(ConnectErrorEvent e) {}

  protected void onPolicyStarted(PolicyStartedEvent e) {}

  protected void onPolicyStartError(PolicyStartErrorEvent e) {}

  protected void onPolicyStopped(PolicyStoppedEvent e) {}

  protected void onBackoffElapsed(BackoffElapsedEvent e) {}

  protected void onClosed(ClosedEvent e) {}

  /** By default, a connection loss closes the session (see {@link #beginClosing(Outcome)}). */
  protected void onRemoteClose(RemoteCloseEvent e) {
    logStartHandleEvent(e);
    beginClosing(Outcome.failed(e.cause()));
  }

  /** By default, a reconnect request closes the session. */
  protected void onReconnect(ReconnectEvent e) {
    logStartHandleEvent(e);
    beginClosing(Outcome.failed(e.cause()));
  }

  /** By default, a close request closes the session. */
  protected void onClientClose(ClientCloseEvent e) {
    logStartHandleEvent(e);
    this.machine.linkCloseFuture(e);
    beginClosing(Outcome.closed());
  }

  protected final ConnectionCtx ctx() {
    return this.machine.ctx();
  }

  protected final void logStartHandleEvent(EntryEvent event) {
    this.logger.debug("[{}][{}]: start handle '{}' event", this.machine.identity(), this, event);
  }

  protected final void transitionTo(EntryState nextState) {
    this.machine.state(nextState);
    this.logger.debug(
        "[{}][{}]: transitioned to '{}' state", this.machine.identity(), this, nextState);
    nextState.enter();
  }

  /**
   * Starts finishing the session with the given outcome. The first outcome wins: if the session is
   * already finishing for some reason, the later reasons are ignored.
   *
   * <p>If the availability policy has been started, it must be stopped first, so the machine moves
   * to {@code STOPPING}, which then moves to {@code CLOSING}. Otherwise, it moves to {@code
   * CLOSING} at once.
   */
  protected final void beginClosing(Outcome outcome) {
    final ConnectionCtx ctx = ctx();
    if (ctx.outcome == null) {
      ctx.outcome = outcome;
    }
    ctx.cancelBackoff();
    if (ctx.policyNeedsStop) {
      transitionTo(new PolicyStoppingState(this.machine));
    } else {
      transitionTo(new ClosingState(this.machine));
    }
  }

  @Override
  public String toString() {
    return this.name;
  }
}
