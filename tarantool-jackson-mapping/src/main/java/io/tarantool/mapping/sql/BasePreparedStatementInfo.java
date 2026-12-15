/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.mapping.sql;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

import org.msgpack.core.MessagePackException;
import org.msgpack.value.MapValue;
import org.msgpack.value.Value;

import io.tarantool.core.protocol.requests.IProtoConstant;

public class BasePreparedStatementInfo implements PreparedStatementInfo {

  private final long id;
  private final long bindParameterCount;
  private final List<BindParameterMetadata> bindMetadata;
  private final List<FieldMetadata> fieldsMetadata;

  public BasePreparedStatementInfo(
      long id,
      long bindParameterCount,
      List<BindParameterMetadata> bindMetadata,
      List<FieldMetadata> fieldsMetadata) {
    this.id = id;
    this.bindParameterCount = bindParameterCount;
    this.bindMetadata = bindMetadata;
    this.fieldsMetadata = fieldsMetadata;
  }

  public static BasePreparedStatementInfo of(MapValue body) {
    Objects.requireNonNull(body, "prepare response body must not be null");
    final Map<Value, Value> map = body.map();

    final long id =
        parseRequiredLong(
            map.get(IProtoConstant.MP_IPROTO_SQL_STMT_ID),
            IProtoConstant.MP_IPROTO_SQL_STMT_ID.toString());
    final long bindParameterCount =
        parseRequiredLong(
            map.get(IProtoConstant.MP_IPROTO_SQL_BIND_COUNT),
            IProtoConstant.MP_IPROTO_SQL_BIND_COUNT.toString());
    final List<FieldMetadata> fieldsMetadata =
        parseCollection(
            map.get(IProtoConstant.MP_IPROTO_SQL_METADATA),
            IProtoConstant.MP_IPROTO_SQL_METADATA.toString(),
            BaseFieldMetadata::of);
    final List<BindParameterMetadata> bindMetadata =
        parseCollection(
            map.get(IProtoConstant.MP_IPROTO_SQL_BIND_METADATA),
            IProtoConstant.MP_IPROTO_SQL_BIND_METADATA.toString(),
            BaseBindParameterMetadata::of);

    return new BasePreparedStatementInfo(id, bindParameterCount, bindMetadata, fieldsMetadata);
  }

  @Override
  public long id() {
    return this.id;
  }

  @Override
  public long bindParameterCount() {
    return this.bindParameterCount;
  }

  @Override
  public List<BindParameterMetadata> bindMetadata() {
    return this.bindMetadata;
  }

  @Override
  public List<FieldMetadata> metadata() {
    return this.fieldsMetadata;
  }

  @Override
  public boolean equals(Object o) {
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    BasePreparedStatementInfo that = (BasePreparedStatementInfo) o;
    return id == that.id
        && bindParameterCount == that.bindParameterCount
        && Objects.equals(bindMetadata, that.bindMetadata)
        && Objects.equals(fieldsMetadata, that.fieldsMetadata);
  }

  @Override
  public int hashCode() {
    return Objects.hash(id, bindParameterCount, bindMetadata, fieldsMetadata);
  }

  private static long parseRequiredLong(Value value, String name) {
    if (value == null || value.isNilValue()) {
      throw new MessagePackException(
          String.format("'%s' parameter is required in prepare response!", name));
    }
    return sneakyThrows(() -> value.asIntegerValue().asLong(), name);
  }

  private static <T> List<T> parseCollection(
      Value value, String name, Function<MapValue, T> entryFunc) {
    if (value == null || value.isNilValue()) {
      return Collections.emptyList();
    }

    final List<Value> entries = sneakyThrows(value::asArrayValue, name).list();
    if (entries.isEmpty()) {
      return Collections.emptyList();
    }

    final List<T> result = new ArrayList<>(entries.size());
    for (Value entry : entries) {
      final MapValue mapValue = sneakyThrows(entry::asMapValue, name);
      result.add(entryFunc.apply(mapValue));
    }
    return result;
  }

  private static <T> T sneakyThrows(Supplier<T> supplier, String name) {
    try {
      return supplier.get();
    } catch (Exception e) {
      throw new MessagePackException(String.format("'%s' parameter have wrong type!", name), e);
    }
  }
}
