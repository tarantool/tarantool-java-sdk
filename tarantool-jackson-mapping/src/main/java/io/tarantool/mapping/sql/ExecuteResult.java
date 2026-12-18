/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.mapping.sql;

import java.util.List;
import java.util.Optional;

import io.tarantool.core.protocol.requests.IProtoConstant;

/**
 * Represents the result of executing a SQL statement in Tarantool via {@code IPROTO_EXECUTE}.
 *
 * <p>Depending on the type of SQL statement, the response contains either:
 *
 * <ul>
 *   <li>Result set {@link #metadata()} and {@link #data()} for queries that return rows (such as
 *       {@code SELECT}, {@code PRAGMA}, or {@code VALUES}), with {@link #sqlInfo()} empty.
 *   <li>Execution statistics in {@link #sqlInfo()} for statements that modify data or schema (such
 *       as {@code INSERT}, {@code UPDATE}, {@code DELETE}, {@code DDL}, or {@code SET}), with
 *       {@link #metadata()} empty.
 * </ul>
 *
 * @param <T> the type of the result set data container (e.g., a list of tuples or mapped objects)
 */
public interface ExecuteResult<T> {

  /**
   * Returns metadata describing the output columns of the result set ({@link
   * IProtoConstant#IPROTO_SQL_METADATA}).
   *
   * <p>Populated only for statements that return rows (such as {@code SELECT}, {@code PRAGMA}, or
   * {@code VALUES}). For statements that do not produce a result set, an empty list is returned.
   *
   * @return a list of {@link FieldMetadata} entries, or an empty list if the statement does not
   *     return a result set
   */
  List<FieldMetadata> metadata();

  /**
   * Returns execution statistics for SQL statements that do not produce a result set ({@link
   * IProtoConstant#IPROTO_SQL_SQL_INFO}).
   *
   * @return an {@link Optional} containing {@link SqlInfo} for DML/DDL/session statements, or
   *     {@link Optional#empty()} for queries that return rows
   */
  Optional<SqlInfo> sqlInfo();

  /**
   * Returns the result set rows produced by the SQL query ({@link IProtoConstant#IPROTO_DATA}).
   *
   * <p>The data is present only if the server returned a result set, i.e. for statements that
   * return rows (such as {@code SELECT}, {@code PRAGMA}, or {@code VALUES}). A query that matched
   * no rows still has data: an empty result set, not {@link Optional#empty()}. For statements that
   * do not produce a result set (when {@link #sqlInfo()} is present) there is no data.
   *
   * @return an {@link Optional} containing the result set, or {@link Optional#empty()} if the
   *     statement does not return a result set
   */
  Optional<T> data();
}
