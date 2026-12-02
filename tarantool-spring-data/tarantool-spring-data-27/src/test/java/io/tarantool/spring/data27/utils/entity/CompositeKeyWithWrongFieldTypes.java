/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data27.utils.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import io.tarantool.spring.data.mapping.model.CompositeKey;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class CompositeKeyWithWrongFieldTypes implements CompositeKey {

  @JsonProperty("id")
  private long id;

  @JsonProperty("secondId")
  private String secondId;

  @JsonProperty("thirdId")
  private boolean thirdId;
}
