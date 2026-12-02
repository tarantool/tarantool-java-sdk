/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data34.utils.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

import io.tarantool.spring.data.core.annotation.IdClass;

@Data
@NoArgsConstructor
@AllArgsConstructor
@IdClass(CompositeKeyWithWrongFieldCount.class)
public class EntityWithWrongCompositeKeyPartsCount {

  @Id
  @JsonProperty("id")
  private long id;

  @Id
  @JsonProperty("secondId")
  private long secondId;
}
