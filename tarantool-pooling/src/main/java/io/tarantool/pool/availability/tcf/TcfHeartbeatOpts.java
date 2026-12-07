/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

import org.msgpack.value.ValueFactory;

import io.tarantool.core.IProtoClient;
import io.tarantool.core.protocol.IProtoRequestOpts;
import io.tarantool.core.protocol.IProtoResponse;

/**
 * Options of the TCF heartbeat: a periodic call of the {@code tcf_is_active} function on a single
 * Tarantool node.
 *
 * <p>The result of each ping defines the role of the node:
 *
 * <ul>
 *   <li><b>active</b> - the function returned {@code true};
 *   <li><b>passive</b> - the function returned {@code false} or the node answered with the "DML is
 *       blocked" or access denied error;
 *   <li><b>failed</b> - any other result. Failed pings are counted in a sliding window.
 * </ul>
 *
 * <p>A passive node is invalidated at once. A failed ping never changes the state immediately: the
 * heartbeat analyzes the last {@link #windowSize} pings. When at least {@link
 * #invalidationThreshold} of them failed, the connection becomes <b>INVALIDATED</b>. Each next
 * failed ping is counted, and when more than {@link #deathThreshold} of them are reached, the
 * connection becomes <b>KILLED</b> and is reconnected. When the number of failures in the window
 * drops below the threshold, an active node becomes <b>ACTIVATED</b> again.
 *
 * <p>For example, if {@link #windowSize} is 4, {@link #invalidationThreshold} is 2 and {@link
 * #deathThreshold} is 4, the first decision is made after 4 pings.
 */
public final class TcfHeartbeatOpts {

  /** Default value for {@link #pingInterval}. */
  public static final Duration DEFAULT_PING_INTERVAL = Duration.ofSeconds(3);

  /** Default value for {@link #invalidationThreshold}. */
  public static final int DEFAULT_INVALIDATION_THRESHOLD = 2;

  /** Default value for {@link #windowSize}. */
  public static final int DEFAULT_WINDOW_SIZE = 4;

  /** Default value for {@link #deathThreshold}. */
  public static final int DEFAULT_DEATH_THRESHOLD = 4;

  /** Default value for {@link #initialDelay}. */
  public static final Duration DEFAULT_INITIAL_DELAY = Duration.ZERO;

  private static final BiFunction<
          IProtoClient, IProtoRequestOpts, CompletableFuture<IProtoResponse>>
      TCF_IS_ACTIVE = (c, opts) -> c.call("tcf_is_active", ValueFactory.emptyArray(), opts);

  /**
   * Interval between pings. It is also used as the timeout of a single ping.
   *
   * <p><i><b>Default</b></i>: 3 seconds.
   */
  private Duration pingInterval;

  /**
   * Count of failed pings within the window that invalidates the connection.
   *
   * <p><i><b>Default</b></i>: {@code 2}.
   */
  private int invalidationThreshold;

  /**
   * Size of the sliding window of the last pings.
   *
   * <p>After the start the heartbeat accumulates the window, and then it slides on each next ping.
   * For example, with the size 4 the first decision about failed pings is made after 4 pings.
   *
   * <p><i><b>Default</b></i>: {@code 4}.
   */
  private int windowSize;

  /**
   * Count of failed pings after the invalidation that moves the connection to the KILLED state.
   *
   * <p>After the invalidation the heartbeat keeps pinging the connection. When this number of
   * failed pings is exceeded, the connection is killed and reconnected.
   *
   * <p><i><b>Default</b></i>: {@code 4}.
   */
  private int deathThreshold;

  /**
   * The delay before the first ping after the heartbeat is launched.
   *
   * <p><i><b>Default</b></i>: zero.
   */
  private Duration initialDelay;

  /**
   * Static method for getting default heartbeat options.
   *
   * @return instance of {@link TcfHeartbeatOpts}
   */
  public static TcfHeartbeatOpts getDefault() {
    return new TcfHeartbeatOpts();
  }

  /** Private constructor for {@link TcfHeartbeatOpts}. */
  private TcfHeartbeatOpts() {
    pingInterval = DEFAULT_PING_INTERVAL;
    invalidationThreshold = DEFAULT_INVALIDATION_THRESHOLD;
    windowSize = DEFAULT_WINDOW_SIZE;
    deathThreshold = DEFAULT_DEATH_THRESHOLD;
    initialDelay = DEFAULT_INITIAL_DELAY;
  }

  /**
   * Set {@link #pingInterval} value.
   *
   * @param interval a new value of the interval, not null
   * @return instance of {@link TcfHeartbeatOpts}
   * @throws IllegalArgumentException when {@code interval} is zero or negative
   */
  public TcfHeartbeatOpts withPingInterval(Duration interval) {
    Objects.requireNonNull(interval);
    if (interval.isNegative() || interval.isZero()) {
      throw new IllegalArgumentException("ping interval must be positive");
    }
    pingInterval = interval;
    return this;
  }

  /**
   * Set {@link #invalidationThreshold} value.
   *
   * @param count a new count of failed pings within the window
   * @return instance of {@link TcfHeartbeatOpts}
   * @throws IllegalArgumentException when {@code count} is zero or negative
   */
  public TcfHeartbeatOpts withInvalidationThreshold(int count) {
    if (count <= 0) {
      throw new IllegalArgumentException("invalidation threshold must be positive");
    }
    invalidationThreshold = count;
    return this;
  }

  /**
   * Set {@link #deathThreshold} value.
   *
   * @param count a new count of failed pings after the invalidation
   * @return instance of {@link TcfHeartbeatOpts}
   * @throws IllegalArgumentException when {@code count} is zero or negative
   */
  public TcfHeartbeatOpts withDeathThreshold(int count) {
    if (count <= 0) {
      throw new IllegalArgumentException("death threshold must be positive");
    }
    deathThreshold = count;
    return this;
  }

  /**
   * Set {@link #windowSize}.
   *
   * @param count a total count of pings in the window
   * @return instance of {@link TcfHeartbeatOpts}
   * @throws IllegalArgumentException when {@code count} is zero or negative
   */
  public TcfHeartbeatOpts withWindowSize(int count) {
    if (count <= 0) {
      throw new IllegalArgumentException("window size must be positive");
    }
    windowSize = count;
    return this;
  }

  /**
   * Sets {@link #initialDelay}.
   *
   * @param delay the delay, not null
   * @return instance of {@link TcfHeartbeatOpts}
   * @throws IllegalArgumentException when {@code delay} is negative
   */
  public TcfHeartbeatOpts withInitialDelay(Duration delay) {
    Objects.requireNonNull(delay);
    if (delay.isNegative()) {
      throw new IllegalArgumentException("initial delay must not be negative");
    }
    this.initialDelay = delay;
    return this;
  }

  /**
   * Getter for {@link #pingInterval}.
   *
   * @return {@link #pingInterval} value
   */
  public Duration pingInterval() {
    return pingInterval;
  }

  /**
   * Getter for {@link #invalidationThreshold}.
   *
   * @return {@link #invalidationThreshold} value
   */
  public int invalidationThreshold() {
    return invalidationThreshold;
  }

  /**
   * Getter for {@link #windowSize}.
   *
   * @return {@link #windowSize} value
   */
  public int windowSize() {
    return windowSize;
  }

  /**
   * Getter for {@link #deathThreshold}.
   *
   * @return {@link #deathThreshold} value
   */
  public int deathThreshold() {
    return deathThreshold;
  }

  /**
   * Returns the function that checks the activity of the node.
   *
   * @return the call of {@code tcf_is_active}
   */
  public BiFunction<IProtoClient, IProtoRequestOpts, CompletableFuture<IProtoResponse>>
      activeFunction() {
    return TCF_IS_ACTIVE;
  }

  /**
   * Getter for {@link #initialDelay}.
   *
   * @return {@link #initialDelay} value
   */
  public Duration initialDelay() {
    return initialDelay;
  }
}
