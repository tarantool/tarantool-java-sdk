/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data34.utils.entity;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.tarantool.spring.data.mapping.model.CompositeKey;

public class CompositeKeyWithWrongFieldCount implements CompositeKey {

  @JsonProperty("id")
  private long id;
}
