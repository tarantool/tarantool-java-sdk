/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf;

import java.util.concurrent.CompletableFuture;

import io.tarantool.core.protocol.IProtoResponse;
import io.tarantool.core.state.Event;

abstract class TcfHeartbeatEvent implements Event {

  private final String name;

  TcfHeartbeatEvent(String name) {
    this.name = name;
  }

  @Override
  public String toString() {
    return this.name;
  }

  static final class StartEvent extends TcfHeartbeatEvent {

    private final CompletableFuture<Void> startFuture;

    StartEvent(CompletableFuture<Void> startFuture) {
      super("TCF_HB_START_EVT");
      this.startFuture = startFuture;
    }

    CompletableFuture<Void> startFuture() {
      return this.startFuture;
    }
  }

  /** An event sent when a response to a ping request is received. */
  static final class PongEvent extends TcfHeartbeatEvent {

    private final IProtoResponse response;

    private final Throwable ex;

    PongEvent(IProtoResponse response, Throwable ex) {
      super("TCF_HB_PONG_EVT");
      this.response = response;
      this.ex = ex;
    }

    IProtoResponse response() {
      return this.response;
    }

    Throwable exception() {
      return this.ex;
    }
  }

  /**
   * An event sent when the ping timer expires, indicating that a ping request should be dispatched.
   */
  static final class SendPingEvent extends TcfHeartbeatEvent {

    static final TcfHeartbeatEvent INSTANCE = new SendPingEvent();

    private SendPingEvent() {
      super("TCF_HB_SEND_PING_EVT");
    }
  }

  static final class StopEvent extends Control {

    private final CompletableFuture<Void> closeFuture;

    private final Throwable cause;

    StopEvent(CompletableFuture<Void> closeFuture, Throwable cause) {
      super("TCF_HB_STOP_EVT");
      this.closeFuture = closeFuture;
      this.cause = cause;
    }

    CompletableFuture<Void> closeFuture() {
      return this.closeFuture;
    }

    Throwable cause() {
      return this.cause;
    }
  }

  /**
   * An event sent when the connection state must be changed to {@link
   * io.tarantool.pool.availability.heartbeat.HeartbeatConstants#ACTIVE_STATE}. That is, to make the
   * connection available to the load balancer.
   */
  static final class ActivateEvent extends Control {

    static final TcfHeartbeatEvent INSTANCE = new ActivateEvent();

    private ActivateEvent() {
      super("TCF_HB_ACTIVATE_EVT");
    }
  }

  /**
   * An event sent when the connection state must be changed to {@link
   * io.tarantool.pool.availability.heartbeat.HeartbeatConstants#INVALIDATE_STATE}. That is, this
   * connection is no longer available to the load balancer.
   */
  static final class InvalidateEvent extends Control {

    static final TcfHeartbeatEvent INSTANCE = new InvalidateEvent();

    private InvalidateEvent() {
      super("TCF_HB_INVALIDATE_EVT");
    }
  }

  /**
   * An event sent when the connection state changes to {@link
   * io.tarantool.pool.availability.heartbeat.HeartbeatConstants#KILL_STATE}, signaling that the
   * connection must be reconnected.
   */
  static final class KillEvent extends Control {

    static final TcfHeartbeatEvent INSTANCE = new KillEvent();

    private KillEvent() {
      super("TCF_HB_KILL_EVT");
    }
  }

  static final class PassiveClusterEvent extends Control {

    static final TcfHeartbeatEvent INSTANCE = new PassiveClusterEvent();

    private PassiveClusterEvent() {
      super("TCF_HB_PASSIVE_CLUSTER_EVT");
    }
  }

  /**
   * A marker class. All event classes extending this class act as control signals and have the
   * highest priority over regular events.
   */
  private abstract static class Control extends TcfHeartbeatEvent {

    Control(String name) {
      super(name);
    }

    @Override
    public final boolean isControl() {
      return true;
    }
  }
}
