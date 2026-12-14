/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.mapping.sql;

import io.tarantool.core.protocol.requests.IProtoConstant;

/**
 * Represents metadata describing a single input bind parameter of a prepared SQL statement in
 * Tarantool (an entry inside {@link IProtoConstant#IPROTO_SQL_BIND_METADATA}).
 *
 * <p>Each entry contains the parameter placeholder name (such as {@code "?"}, {@code ":name"}) and
 * its expected SQL data type inferred during statement preparation.
 *
 * @see PreparedStatementInfo
 */
public interface BindParameterMetadata {

  /**
   * Name of bind parameter.
   *
   * @return never null or blank.
   */
  String name();

  /**
   * Type of bind parameter.
   *
   * @return never null or blank.
   */
  String type();
}
