/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.mapping.sql;

import java.util.List;

import io.tarantool.core.protocol.requests.IProtoConstant;

/**
 * Contains metadata and execution details returned by Tarantool in response to an {@link
 * IProtoConstant#IPROTO_TYPE_PREPARE}).
 *
 * <p>Represents a compiled SQL statement cached within the current Tarantool session, providing its
 * server-side identifier ({@link #id()}) for subsequent {@link IProtoConstant#IPROTO_TYPE_EXECUTE}
 * calls along with descriptions of input bind parameters and output result columns.
 */
public interface PreparedStatementInfo {

  /** The identifier of the cached prepared statement. Use it to execute the statement. */
  long id();

  /** Count of bound parameters. */
  long bindParameterCount();

  /**
   * Metadata describing the input bind parameters ({@code ?}, {@code :name}) expected by a prepared
   * SQL statement ({@link IProtoConstant#IPROTO_SQL_BIND_METADATA}).
   *
   * <p>Returned only in {@code IPROTO_PREPARE} responses. Each entry specifies the parameter
   * placeholder name and its inferred SQL type (which may be {@code "ANY"} if the type cannot be
   * determined at compile time). If the statement has no parameters, this list is empty.
   *
   * @return never null. May be empty if there are no bound parameters.
   * @see BindParameterMetadata
   */
  List<BindParameterMetadata> bindMetadata();

  /**
   * Metadata describing the output columns of a result set produced by a SQL query ({@link
   * IProtoConstant#IPROTO_SQL_METADATA}, key {@code 0x32}).
   *
   * <p>Present in both {@code IPROTO_PREPARE} and {@code IPROTO_EXECUTE} responses, but only for
   * queries that return rows (such as {@code SELECT}, {@code PRAGMA}, or {@code VALUES}). For
   * statements that do not produce a result set (e.g., {@code INSERT}, {@code UPDATE}, {@code
   * DELETE}, or {@code DDL}), this metadata is absent (empty).
   *
   * <p>Each column entry always includes the column name/alias and SQL type, and may include
   * extended attributes (collation, nullability, auto-increment flag, and original span) when
   * {@code sql_full_metadata} is enabled in the session.
   *
   * @return never null. May be empty if there are no metadata.
   */
  List<FieldMetadata> metadata();
}
