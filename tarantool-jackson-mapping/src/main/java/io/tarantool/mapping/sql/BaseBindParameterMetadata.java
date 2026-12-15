/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.mapping.sql;

import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import org.msgpack.core.MessagePackException;
import org.msgpack.value.MapValue;
import org.msgpack.value.Value;

import io.tarantool.core.protocol.requests.IProtoConstant;

public class BaseBindParameterMetadata implements BindParameterMetadata {

  private final String name;
  private final String type;

  public BaseBindParameterMetadata(String name, String type) {
    this.name = name;
    this.type = type;
  }

  public static BaseBindParameterMetadata of(MapValue raw) {
    Objects.requireNonNull(raw);
    final Map<Value, Value> rawAsMap = raw.map();
    final String name =
        parseRequiredString(
            rawAsMap.get(IProtoConstant.MP_IPROTO_SQL_FIELD_NAME),
            IProtoConstant.MP_IPROTO_SQL_FIELD_NAME.toString());
    final String type =
        parseRequiredString(
            rawAsMap.get(IProtoConstant.MP_IPROTO_SQL_FIELD_TYPE),
            IProtoConstant.MP_IPROTO_SQL_FIELD_TYPE.toString());

    return new BaseBindParameterMetadata(name, type);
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
  public boolean equals(Object o) {
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    BaseBindParameterMetadata that = (BaseBindParameterMetadata) o;
    return Objects.equals(name, that.name) && Objects.equals(type, that.type);
  }

  @Override
  public int hashCode() {
    return Objects.hash(name, type);
  }

  private static String parseRequiredString(Value value, String name) {
    if (value == null || value.isNilValue()) {
      throw new MessagePackException(
          String.format("'%s' parameter is required in sql bind parameter metadata!", name));
    }
    return sneakyThrows(() -> value.asStringValue().asString(), name);
  }

  private static <T> T sneakyThrows(Supplier<T> supplier, String name) {
    try {
      return supplier.get();
    } catch (Exception e) {
      throw new MessagePackException(String.format("'%s' parameter have wrong type!", name), e);
    }
  }
}
