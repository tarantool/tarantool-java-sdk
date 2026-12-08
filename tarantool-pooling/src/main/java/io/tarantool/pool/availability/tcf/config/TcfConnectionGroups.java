/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf.config;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import io.tarantool.pool.InstanceConnectionGroup;
import io.tarantool.pool.availability.AvailabilityPolicy;
import io.tarantool.pool.availability.tcf.TcfAvailabilityPolicy;
import io.tarantool.pool.availability.tcf.TcfHeartbeatOpts;

/**
 * Builds the list of {@link InstanceConnectionGroup}s for a TCF connection, partitioning the
 * supplied nodes into an <i>active</i> set and zero or more <i>passive</i> groups.
 *
 * <p>The addresses of the active groups are remembered and passed to every group's {@link
 * TcfAvailabilityPolicy}: a node whose address is in the active set starts in the active state,
 * every other node starts invalidated (passive) and is promoted by the heartbeat only when the
 * corresponding cluster becomes active.
 *
 * <p>Usage:
 *
 * <pre>{@code
 * List<InstanceConnectionGroup> groups = TcfConnectionGroups.ofActive(activeGroups)
 *     .addPassive(passiveGroups)
 *     .build();
 * }</pre>
 */
public final class TcfConnectionGroups {

  private final Set<InetSocketAddress> active = new HashSet<>();

  private final List<TcfConnectionGroup> nodes = new ArrayList<>();

  /**
   * Creates a groups builder seeded with the active cluster's groups. Their addresses are recorded
   * as active so that the resulting {@link TcfAvailabilityPolicy} starts them in the active state.
   *
   * @param activeGroups groups of the initially active cluster, must contain at least one group
   * @throws NullPointerException if {@code activeGroups} is {@code null}
   * @throws IllegalArgumentException if {@code activeGroups} is empty
   */
  private TcfConnectionGroups(List<TcfConnectionGroup> activeGroups) {
    Objects.requireNonNull(activeGroups);
    if (activeGroups.isEmpty()) {
      throw new IllegalArgumentException("Active group must have at least one connection!");
    }
    activeGroups.stream().map(TcfConnectionGroup::address).forEach(active::add);
    this.nodes.addAll(activeGroups);
  }

  /**
   * Static factory.
   *
   * @param active groups of the initially active cluster, must contain at least one group
   * @return a new {@link TcfConnectionGroups}, never {@code null}
   */
  public static TcfConnectionGroups ofActive(List<TcfConnectionGroup> active) {
    return new TcfConnectionGroups(active);
  }

  /**
   * Adds the passive cluster's groups. Their addresses are not added to the active set, so the
   * resulting {@link TcfAvailabilityPolicy} starts them invalidated and they are promoted only when
   * the heartbeat detects that their cluster has become active.
   *
   * @param passiveGroup groups of the passive cluster, must not be {@code null} (may be empty to
   *     add none, though that defeats the purpose of a TCF connection)
   * @return this builder, for chaining
   * @throws NullPointerException if {@code passiveGroup} is {@code null}
   */
  public TcfConnectionGroups addPassive(List<TcfConnectionGroup> passiveGroup) {
    this.nodes.addAll(Objects.requireNonNull(passiveGroup));
    return this;
  }

  /**
   * Builds the final list of {@link InstanceConnectionGroup}s for {@code
   * IProtoClientPool.setGroups}.
   *
   * <p>Each group is created with eager connection and its own {@link TcfAvailabilityPolicy}
   * sharing the common active-address set. If a group did not set heartbeat options, the default
   * ({@link TcfHeartbeatOpts#getDefault()}) is used.
   *
   * @return the list of connection groups, never {@code null}
   */
  public List<InstanceConnectionGroup> build() {
    return this.nodes.stream()
        .map(
            t -> {
              final AvailabilityPolicy policy =
                  new TcfAvailabilityPolicy(
                      t.opts() == null ? TcfHeartbeatOpts.getDefault() : t.opts(), this.active);
              return InstanceConnectionGroup.builder()
                  .eager()
                  .withAvailabilityPolicy(policy)
                  .withTag(t.tag())
                  .withHost(t.address().getHostName())
                  .withPort(t.address().getPort())
                  .withUser(t.user())
                  .withPassword(t.password())
                  .withSize(t.connectionCount())
                  .withAuthType(t.authType())
                  .withFlushConsolidationHandler(t.flushConsolidationHandler())
                  .build();
            })
        .collect(Collectors.toList());
  }
}
