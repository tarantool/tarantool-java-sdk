/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.testcontainers.containers;

import java.util.Map;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

@Setter
@Getter
@ToString
@EqualsAndHashCode
public class Group {

  private Map<String, Object> app;
  private Map<String, Object> sharding;
  private Map<String, Object> replication;
  private Map<String, Replicaset> replicasets;
}
