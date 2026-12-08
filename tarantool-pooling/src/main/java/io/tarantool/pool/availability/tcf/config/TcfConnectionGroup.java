/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf.config;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Objects;

import io.netty.handler.flush.FlushConsolidationHandler;

import io.tarantool.core.protocol.requests.IProtoAuth.AuthType;
import io.tarantool.pool.availability.tcf.TcfHeartbeatOpts;

/**
 * Fluent configuration of a single TCF connection group: the address and credentials of one
 * Tarantool node, the number of connections to open to it, and the heartbeat options that drive its
 * active/passive status. A group is either {@link TcfConnectionGroups#ofActive(List)} active} or
 * {@link TcfConnectionGroups#addPassive(List) passive} depending on which collection of {@link
 * TcfConnectionGroups} it is added to.
 *
 * <p>Instances are created via {@link #builder()} and configured with the {@code withX} methods.
 */
public final class TcfConnectionGroup {

  private InetSocketAddress address;

  private String user;

  private String password;

  private int connectionCount;

  private AuthType authType;

  private FlushConsolidationHandler flushConsolidationHandler;

  private TcfHeartbeatOpts heartbeatOpts;
  private String tag;

  /**
   * Creates a new empty group to be configured with the {@code withX} methods.
   *
   * @return a new mutable {@link TcfConnectionGroup}, never {@code null}
   */
  public static TcfConnectionGroup builder() {
    return new TcfConnectionGroup();
  }

  /**
   * Sets the address of the Tarantool node this group connects to.
   *
   * @param address node address, must be set before {@link TcfConnectionGroups#build()}
   */
  public TcfConnectionGroup withAddress(InetSocketAddress address) {
    this.address = address;
    return this;
  }

  /**
   * Sets the number of connections to open to the node.
   *
   * @param count number of connections, must be {@code > 0} for a usable group
   */
  public TcfConnectionGroup withConnectionCount(int count) {
    this.connectionCount = count;
    return this;
  }

  /**
   * Sets the Tarantool user to authenticate as.
   *
   * @param user Tarantool username, must be set before {@link TcfConnectionGroups#build()}
   */
  public TcfConnectionGroup withUser(String user) {
    this.user = user;
    return this;
  }

  /**
   * Sets the password for {@link #withUser(String) user}.
   *
   * @param password password, must be set before {@link TcfConnectionGroups#build()}
   */
  public TcfConnectionGroup withPassword(String password) {
    this.password = password;
    return this;
  }

  /**
   * Sets the Tarantool authentication type. If not set, the pool default ({@link
   * AuthType#CHAP_SHA1}) is used.
   *
   * @param authType authentication type, may be {@code null} for the default
   */
  public TcfConnectionGroup withAuthType(AuthType authType) {
    this.authType = authType;
    return this;
  }

  /**
   * Sets the Netty flush consolidation handler applied to the group's connections. If not set, the
   * pool default is used.
   *
   * @param handler flush consolidation handler, may be {@code null} for the default
   */
  public TcfConnectionGroup withFlushConsolidationHandler(FlushConsolidationHandler handler) {
    this.flushConsolidationHandler = handler;
    return this;
  }

  /**
   * Sets the heartbeat options that drive this group's active/passive status detection.
   *
   * @param opts heartbeat options, must not be {@code null}
   */
  public TcfConnectionGroup withHeartbeatOpts(TcfHeartbeatOpts opts) {
    this.heartbeatOpts = Objects.requireNonNull(opts);
    return this;
  }

  /**
   * Sets the tag identifying this group in the pool and in the balancer's round-robin. Must be
   * unique across all groups passed to {@link TcfConnectionGroups}.
   *
   * @param tag group tag, must be set before {@link TcfConnectionGroups#build()}
   */
  public TcfConnectionGroup withTag(String tag) {
    this.tag = tag;
    return this;
  }

  /**
   * @return the {@link #withTag(String) tag}, or {@code null} if not set
   */
  public String tag() {
    return this.tag;
  }

  /**
   * @return the {@link #withAddress(InetSocketAddress) address}, or {@code null} if not set
   */
  public InetSocketAddress address() {
    return this.address;
  }

  /**
   * @return the {@link #withUser(String) user}, or {@code null} if not set
   */
  public String user() {
    return this.user;
  }

  /**
   * @return the {@link #withPassword(String) password}, or {@code null} if not set
   */
  public String password() {
    return this.password;
  }

  /**
   * @return the {@link #withConnectionCount(int) connection count}, or {@code 0} if not set
   */
  public int connectionCount() {
    return this.connectionCount;
  }

  /**
   * @return the {@link #withAuthType(AuthType) auth type}, or {@code null} if not set
   */
  public AuthType authType() {
    return this.authType;
  }

  /**
   * @return the {@link #withFlushConsolidationHandler(FlushConsolidationHandler) flush
   *     consolidation handler}, or {@code null} if not set
   */
  public FlushConsolidationHandler flushConsolidationHandler() {
    return this.flushConsolidationHandler;
  }

  /**
   * @return the {@link #withHeartbeatOpts(TcfHeartbeatOpts) heartbeat options}, or {@code null} if
   *     not set
   */
  public TcfHeartbeatOpts opts() {
    return this.heartbeatOpts;
  }
}
