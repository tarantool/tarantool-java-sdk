/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.mapping.sql;

import java.util.Optional;

import io.tarantool.core.protocol.requests.IProtoConstant;

/**
 * Represents metadata describing a single field (column) in a Tarantool SQL result set (an entry
 * inside {@link IProtoConstant#IPROTO_SQL_METADATA}).
 *
 * <p>When {@code sql_full_metadata} is enabled in the Tarantool session, it may also include
 * extended column attributes.
 */
public interface FieldMetadata {

  /**
   * Name of field.
   *
   * @return never null or blank.
   */
  String name();

  /**
   * Type of field.
   *
   * @return never null or blank.
   * @see <a
   *     href="https://www.tarantool.io/en/doc/latest/platform/ddl_dml/value_store/#data-types">Documentation</a>
   */
  String type();

  /**
   * Returns the collation name used for string comparison and sorting in this column, such as
   * {@code "unicode"} or {@code "unicode_ci"} ({@link IProtoConstant#IPROTO_SQL_FIELD_COLL}).
   *
   * <p>This field is optional and is only returned by Tarantool when {@code sql_full_metadata} is
   * enabled in the session and a non-default collation is explicitly configured for the column
   * (columns with the default {@code "binary"} collation omit this field).
   *
   * @return the collation name, or {@link Optional#empty()} if {@code sql_full_metadata} is
   *     disabled or the column uses the default binary collation
   * @see <a
   *     href="https://www.tarantool.io/en/doc/latest/platform/ddl_dml/value_store/#collations">Documentation</a>
   */
  Optional<String> collation();

  /**
   * Indicates whether the column can contain {@code NULL} values ({@link
   * IProtoConstant#IPROTO_SQL_FIELD_IS_NULLABLE}).
   *
   * <p>This field is optional and is only returned by Tarantool when {@code sql_full_metadata} is
   * enabled in the session.
   *
   * @return {@code true} if the column allows {@code NULL} values, {@code false} if it is
   *     non-nullable, or {@link Optional#empty()} if {@code sql_full_metadata} is disabled
   */
  Optional<Boolean> isNullable();

  /**
   * Indicates whether the column is auto-incremented (i.e., backed by a Tarantool sequence) ({@link
   * IProtoConstant#IPROTO_SQL_FIELD_IS_AUTOINCREMENT}).
   *
   * <p>This field is optional and is only returned by Tarantool when {@code sql_full_metadata} is
   * enabled in the session and the column are an integer primary key field.
   *
   * @return {@code true} if the column is auto-incremented, {@code false} if it is not, or {@link
   *     Optional#empty()} if {@code sql_full_metadata} is disabled or the attribute is not
   *     applicable
   */
  Optional<Boolean> isAutoIncrement();

  /**
   * Returns the original SQL expression (span) of the column as written in the query before
   * applying an alias ({@link IProtoConstant#IPROTO_SQL_FIELD_SPAN}).
   *
   * <p>This field is optional and is only returned by Tarantool when {@code sql_full_metadata} is
   * enabled in the session and the original expression differs from the resulting column name (for
   * example, when an alias {@code AS ...} or quotes are used).
   *
   * @return the original column expression, or {@link Optional#empty()}} if {@code
   *     sql_full_metadata} is disabled or the span matches the column name
   */
  Optional<String> span();
}
