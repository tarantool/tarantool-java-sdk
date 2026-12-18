/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.mapping.sql;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import org.msgpack.core.MessagePackException;
import org.msgpack.value.MapValue;
import org.msgpack.value.Value;

import io.tarantool.core.protocol.requests.IProtoConstant;

public class BaseFieldMetadata implements FieldMetadata {

  private final String name;
  private final String type;

  // optional
  private final String collation;
  private final Boolean isNullable;
  private final Boolean isAutoIncrement;
  private final String span;

  public BaseFieldMetadata(
      String name,
      String type,
      String collation,
      Boolean isNullable,
      Boolean isAutoIncrement,
      String span) {
    this.name = name;
    this.type = type;
    this.collation = collation;
    this.isNullable = isNullable;
    this.isAutoIncrement = isAutoIncrement;
    this.span = span;
  }

  public static BaseFieldMetadata of(MapValue raw) {
    Objects.requireNonNull(raw, "raw must not be null!");
    final Map<Value, Value> map = raw.map();

    final String name =
        parseRequiredString(
            map.get(IProtoConstant.MP_IPROTO_SQL_FIELD_NAME),
            IProtoConstant.MP_IPROTO_SQL_FIELD_NAME.toString());

    final String type =
        parseRequiredString(
            map.get(IProtoConstant.MP_IPROTO_SQL_FIELD_TYPE),
            IProtoConstant.MP_IPROTO_SQL_FIELD_TYPE.toString());

    final String collation =
        parseString(
            map.get(IProtoConstant.MP_IPROTO_SQL_FIELD_COLL),
            IProtoConstant.MP_IPROTO_SQL_FIELD_COLL.toString());

    final Boolean isNullable =
        parseBoolean(
            map.get(IProtoConstant.MP_IPROTO_SQL_FIELD_IS_NULLABLE),
            IProtoConstant.MP_IPROTO_SQL_FIELD_IS_NULLABLE.toString());

    final Boolean isAutoIncrement =
        parseBoolean(
            map.get(IProtoConstant.MP_IPROTO_SQL_FIELD_IS_AUTOINCREMENT),
            IProtoConstant.MP_IPROTO_SQL_FIELD_IS_AUTOINCREMENT.toString());

    final String span =
        parseString(
            map.get(IProtoConstant.MP_IPROTO_SQL_FIELD_SPAN),
            IProtoConstant.MP_IPROTO_SQL_FIELD_SPAN.toString());

    return new BaseFieldMetadata(name, type, collation, isNullable, isAutoIncrement, span);
  }

  @Override
  public String name() {
    return this.name;
  }

  @Override
  public String type() {
    return this.type;
  }

  @Override
  public Optional<String> collation() {
    return Optional.ofNullable(this.collation);
  }

  @Override
  public Optional<Boolean> isNullable() {
    return Optional.ofNullable(this.isNullable);
  }

  @Override
  public Optional<Boolean> isAutoIncrement() {
    return Optional.ofNullable(this.isAutoIncrement);
  }

  @Override
  public Optional<String> span() {
    return Optional.ofNullable(this.span);
  }

  @Override
  public boolean equals(Object o) {
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    BaseFieldMetadata that = (BaseFieldMetadata) o;
    return Objects.equals(name, that.name)
        && Objects.equals(type, that.type)
        && Objects.equals(collation, that.collation)
        && Objects.equals(isNullable, that.isNullable)
        && Objects.equals(isAutoIncrement, that.isAutoIncrement)
        && Objects.equals(span, that.span);
  }

  @Override
  public int hashCode() {
    return Objects.hash(name, type, collation, isNullable, isAutoIncrement, span);
  }

  @Override
  public String toString() {
    return "BaseFieldMetadata{"
        + "name='"
        + name
        + '\''
        + ", type='"
        + type
        + '\''
        + ", collation='"
        + collation
        + '\''
        + ", isNullable="
        + isNullable
        + ", isAutoIncrement="
        + isAutoIncrement
        + ", span='"
        + span
        + '\''
        + '}';
  }

  private static String parseRequiredString(Value value, String name) {
    if (value == null || value.isNilValue()) {
      throw new MessagePackException(
          String.format("'%s' parameter is required in sql field metadata!", name));
    }
    return sneakyThrows(() -> value.asStringValue().asString(), name);
  }

  private static String parseString(Value value, String name) {
    if (value == null || value.isNilValue()) {
      return null;
    }
    return sneakyThrows(() -> value.asStringValue().asString(), name);
  }

  private static Boolean parseBoolean(Value value, String name) {
    if (value == null || value.isNilValue()) {
      return null;
    }
    return sneakyThrows(() -> value.asBooleanValue().getBoolean(), name);
  }

  private static <T> T sneakyThrows(Supplier<T> supplier, String name) {
    try {
      return supplier.get();
    } catch (Exception e) {
      throw new MessagePackException(String.format("'%s' parameter have wrong type!", name), e);
    }
  }
}
